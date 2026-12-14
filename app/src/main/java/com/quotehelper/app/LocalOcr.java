package com.quotehelper.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 无网时的识别通道：ML Kit 中文离线模型（随 APK 一起装，不需要联网）。
 *
 * 手写单子的表格，ML Kit 经常把“同一行的几列”切成好几个独立的 Line，
 * 于是“螺丝 10 2 20”变成了四行文字，逐行解析自然什么都拼不出来。
 * 所以这里先把识别结果按纵向位置合并成“视觉行”，再交给解析器。
 */
public final class LocalOcr {

    public interface Callback {
        void onResult(List<QuoteItem> items, String rawText);
        void onError(Exception e);
    }

    /**
     * 识别器整个进程共用一个。
     * 早先每次识别都 getClient() 新建一个又从不 close()，模型句柄会一直攒着不还。
     */
    private static TextRecognizer client;

    private static synchronized TextRecognizer client() {
        if (client == null) {
            client = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        }
        return client;
    }

    /** Activity 销毁时调用，把模型句柄还回去 */
    public static synchronized void close() {
        if (client == null) return;
        try {
            client.close();
        } catch (Throwable ignored) {
        }
        client = null;
    }

    private LocalOcr() {}

    public static void recognize(Bitmap bmp, Callback cb) {
        final Bitmap input;
        try {
            input = prepare(bmp);
        } catch (Exception e) {
            cb.onError(e);
            return;
        }

        try {
            InputImage image = InputImage.fromBitmap(input, 0);
            client().process(image)
                    .addOnSuccessListener(result -> {
                        try {
                            List<OcrLine> raw = new ArrayList<>();
                            for (Text.TextBlock block : result.getTextBlocks()) {
                                for (Text.Line line : block.getLines()) {
                                    Rect box = line.getBoundingBox();
                                    if (box == null) continue;
                                    raw.add(new OcrLine(line.getText(), box.left, box.top, box.right, box.bottom));
                                }
                            }
                            List<OcrLine> merged = mergeRows(raw);
                            List<QuoteItem> items = OcrParser.parseLines(merged);
                            cb.onResult(items, joinAll(merged));
                        } finally {
                            release(input, bmp);
                        }
                    })
                    .addOnFailureListener(e -> {
                        release(input, bmp);
                        cb.onError(e);
                    });
        } catch (Exception e) {
            release(input, bmp);
            cb.onError(e);
        }
    }

    /** 放大和调色后的中间图用完就还；原始图归调用方管 */
    private static void release(Bitmap made, Bitmap original) {
        if (made != null && made != original && !made.isRecycled()) {
            made.recycle();
        }
    }

    /**
     * 老手机拍的图常常只有 700～900 像素宽，手写字在 ML Kit 眼里太小。
     * 长边不足 1600 就放大，顺带提一点对比度，让铅笔字更清楚。
     */
    private static Bitmap prepare(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.max(w, h);

        float scale = 1f;
        if (side < 1600) {
            scale = Math.min(2.2f, 1600f / side);
        }

        Bitmap out = src;
        if (scale > 1.05f) {
            out = Bitmap.createScaledBitmap(src, Math.round(w * scale), Math.round(h * scale), true);
        }

        // 轻度提对比 + 提亮，避免阴影处一片灰
        try {
            Bitmap styled = Bitmap.createBitmap(out.getWidth(), out.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(styled);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            ColorMatrix cm = new ColorMatrix(new float[]{
                    1.25f, 0, 0, 0, 12,
                    0, 1.25f, 0, 0, 12,
                    0, 0, 1.25f, 0, 12,
                    0, 0, 0, 1, 0
            });
            p.setColorFilter(new ColorMatrixColorFilter(cm));
            c.drawBitmap(out, 0, 0, p);
            if (out != src) out.recycle();
            return styled;
        } catch (Throwable t) {
            return out;
        }
    }

    /**
     * 把“纵向重叠”的文字块并成一行，再按 x 排序拼起来。
     * 判定用“重叠高度 / 较小行高”，比绝对像素稳，图片放大后也不会失效。
     */
    static List<OcrLine> mergeRows(List<OcrLine> lines) {
        List<OcrLine> out = new ArrayList<>();
        if (lines == null || lines.isEmpty()) return out;

        List<OcrLine> sorted = new ArrayList<>(lines);
        Collections.sort(sorted, new Comparator<OcrLine>() {
            @Override
            public int compare(OcrLine a, OcrLine b) {
                int ya = (a.top + a.bottom) / 2;
                int yb = (b.top + b.bottom) / 2;
                if (ya != yb) return ya < yb ? -1 : 1;
                return a.left < b.left ? -1 : (a.left == b.left ? 0 : 1);
            }
        });

        List<List<OcrLine>> rows = new ArrayList<>();
        for (OcrLine line : sorted) {
            List<OcrLine> target = null;
            for (int i = rows.size() - 1; i >= 0 && i >= rows.size() - 3; i--) {
                List<OcrLine> row = rows.get(i);
                OcrLine first = row.get(0);
                if (sameRow(first, line)) {
                    target = row;
                    break;
                }
            }
            if (target == null) {
                target = new ArrayList<>();
                rows.add(target);
            }
            target.add(line);
        }

        for (List<OcrLine> row : rows) {
            Collections.sort(row, new Comparator<OcrLine>() {
                @Override
                public int compare(OcrLine a, OcrLine b) {
                    return a.left < b.left ? -1 : (a.left == b.left ? 0 : 1);
                }
            });
            StringBuilder sb = new StringBuilder();
            int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = 0, bottom = 0;
            for (int i = 0; i < row.size(); i++) {
                OcrLine l = row.get(i);
                if (i > 0) sb.append(' ');
                sb.append(l.text);
                left = Math.min(left, l.left);
                top = Math.min(top, l.top);
                right = Math.max(right, l.right);
                bottom = Math.max(bottom, l.bottom);
            }
            out.add(new OcrLine(sb.toString(), left, top, right, bottom));
        }
        return out;
    }

    private static boolean sameRow(OcrLine a, OcrLine b) {
        int overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        int hA = a.bottom - a.top;
        int hB = b.bottom - b.top;
        int minH = Math.max(1, Math.min(hA, hB));
        if (overlap <= 0) return false;
        // 重叠超过较矮那行的一半，就算同一行
        if (overlap * 2 >= minH) return true;
        // 手写时基线容易歪，再放宽一点：中心几乎等高也算
        int ca = (a.top + a.bottom) / 2;
        int cb = (b.top + b.bottom) / 2;
        int gap = Math.abs(ca - cb);
        return gap * 3 <= Math.max(hA, hB);
    }

    private static String joinAll(List<OcrLine> lines) {
        StringBuilder sb = new StringBuilder();
        for (OcrLine l : lines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(l.text);
        }
        return sb.toString();
    }
}
