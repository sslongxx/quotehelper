package com.quotehelper.app;

import android.content.Context;
import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 无网时的识别通道：PP-OCRv6 small 离线模型（ONNX，随 APK 一起装，不需要联网）。
 *
 * 模型本身按文本框出结果，这里再把“纵向重叠”的框合并成视觉行，
 * 然后交给 OcrParser 抽品名 / 单价 / 数量。
 */
public final class LocalOcr {

    public interface Callback {
        void onResult(List<QuoteItem> items, String rawText);
        void onError(Exception e);
    }

    private LocalOcr() {}

    /**
     * 同步识别（调用方已经在后台线程里，比如 MainActivity 的 pool）。
     * 模型首次加载约 1～2 秒，之后整个进程复用。
     */
    public static void recognize(Context ctx, Bitmap bmp, Callback cb) {
        try {
            OnnxOcr.init(ctx);
            List<OcrLine> raw = OnnxOcr.recognize(bmp);
            List<OcrLine> merged = mergeRows(raw);
            List<QuoteItem> items = OcrParser.parseLines(merged);
            cb.onResult(items, joinAll(merged));
        } catch (Exception e) {
            cb.onError(e);
        }
    }

    /** 启动后在后台预加载模型；失败无所谓，真正识别时会再试一次并报错 */
    public static void warmup(Context ctx) {
        try {
            OnnxOcr.warmup(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** Activity 销毁时调用，把模型占用的内存还回去 */
    public static void close() {
        OnnxOcr.close();
    }

    /**
     * 把“纵向重叠”的文字框并成一行，再按 x 排序拼起来。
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
