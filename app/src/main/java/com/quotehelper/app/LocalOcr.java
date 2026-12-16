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
            // 只和最近几行里已有的框逐个比：同一行里框高矮不一，只比第一个框容易漏
            for (int i = rows.size() - 1; i >= 0 && i >= rows.size() - 3; i--) {
                List<OcrLine> row = rows.get(i);
                for (int j = row.size() - 1; j >= 0 && j >= row.size() - 4; j--) {
                    if (sameRow(row.get(j), line)) {
                        target = row;
                        break;
                    }
                }
                if (target != null) break;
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
            for (List<OcrLine> part : splitColumns(row)) {
                out.add(combine(part));
            }
        }
        return out;
    }

    /**
     * 两栏并排的单据：左右各是一条完整明细，纵向又是同一行，直接合并会变成
     * “苹果 5 2 10 香蕉 6 3 18”，解析时前半条就丢了。
     *
     * 这里只在「大间隙」处试切：间隙足够宽（超过行高 1.5 倍），并且切开后
     * 左右两半各自都能解析成一条完整明细（都有品名、数量），才真正拆开。
     * 普通四列表格的「螺丝 | 10 | 2 | 20」切开后单个数解析不出明细，不会被误拆。
     */
    static List<List<OcrLine>> splitColumns(List<OcrLine> row) {
        List<List<OcrLine>> parts = new ArrayList<>();
        if (row == null || row.isEmpty()) return parts;
        if (row.size() < 2) {
            parts.add(row);
            return parts;
        }

        int[] hs = new int[row.size()];
        for (int i = 0; i < row.size(); i++) {
            OcrLine l = row.get(i);
            hs[i] = Math.max(1, l.bottom - l.top);
        }
        java.util.Arrays.sort(hs);
        int rowH = hs[hs.length / 2];
        int minGap = Math.max(24, Math.round(rowH * 1.5f));

        // 记录每个可能的分割点：前缀最大右边界到后一个框左边界的空隙
        int n = row.size();
        int[] splitAt = new int[n]; // 0 表示不切；否则为下标（左侧最后一个框的下标）
        int maxRight = row.get(0).right;
        for (int i = 1; i < n; i++) {
            OcrLine cur = row.get(i);
            int gap = cur.left - maxRight;
            if (gap > minGap) {
                boolean leftOk = parsesAsItem(row, 0, i - 1);
                boolean rightOk = parsesAsItem(row, i, n - 1);
                if (leftOk && rightOk) {
                    splitAt[i] = 1;
                }
            }
            maxRight = Math.max(maxRight, cur.right);
        }

        // 从最靠左的可行点递归切，保证多栏时也能逐段拆开
        int cut = -1;
        for (int i = 1; i < n; i++) {
            if (splitAt[i] == 1) {
                cut = i;
                break;
            }
        }
        if (cut < 0) {
            parts.add(row);
            return parts;
        }
        parts.addAll(splitColumns(new ArrayList<>(row.subList(0, cut))));
        parts.addAll(splitColumns(new ArrayList<>(row.subList(cut, n))));
        return parts;
    }

    private static boolean parsesAsItem(List<OcrLine> row, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(row.get(i).text);
        }
        QuoteItem it = OcrParser.parseLine(sb.toString());
        if (it == null) return false;
        String name = it.name == null ? "" : it.name.trim();
        return !name.isEmpty() && !"—".equals(name);
    }

    private static OcrLine combine(List<OcrLine> row) {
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
        return new OcrLine(sb.toString(), left, top, right, bottom);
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
