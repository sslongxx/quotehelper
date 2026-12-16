package com.quotehelper.app;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 离线 OCR 引擎：PaddleOCR 的 PP-OCRv6 small（ONNX 模型）。
 *
 * 整条链路都在手机上跑，不联网：
 *   1. DBNet 检测：模型输出每个像素“属于文字”的概率，阈值化后取连通域当文本框；
 *   2. SVTR 识别：把每个文本框裁出来缩到 48 高，逐行识别出文字（CTC 解码）。
 *
 * 模型与字典放在 assets/ocr/，随 APK 一起安装。首次识别时加载（约 1～2 秒），
 * 之后整个进程复用同一份 session。
 *
 * 运行线程：{@link #recognize} 会阻塞到识别结束，必须在后台线程调用。
 */
public final class OnnxOcr {

    private static final String DET_MODEL = "ocr/PP-OCRv6_det_small.onnx";
    private static final String REC_MODEL = "ocr/PP-OCRv6_rec_small.onnx";
    private static final String KEYS_FILE = "ocr/keys.txt";

    /** 检测时长边最多压到这么大：再大手机就慢了，再小字会糊 */
    private static final int DET_MAX_SIDE = 1280;
    /** 照片太小时放大到这个长边，否则小字检不出来 */
    private static final int DET_MIN_SIDE = 960;

    /** 概率图二值化阈值 */
    private static final float DET_THRESH = 0.3f;
    /** 文本框平均置信度下限 */
    private static final float BOX_THRESH = 0.5f;

    /** 识别输入高度固定 48（模型要求） */
    private static final int REC_H = 48;
    /** 识别输入宽度下限：太窄的框补零到 320，和 PaddleOCR 默认一致 */
    private static final int REC_MIN_W = 320;
    /** 识别输入宽度上限：很长的行压到这个宽度内，避免一张巨图拖垮内存 */
    private static final int REC_MAX_W = 960;

    /** 一行文字的平均置信度低于这个值就当没认出来 */
    private static final float TEXT_SCORE = 0.5f;

    /* 整个进程共用，懒加载；close() 后置空 */
    private static OrtEnvironment env;
    private static OrtSession det;
    private static OrtSession rec;
    /** CTC 解码用字符表：0 是 blank，末尾补一个空格（与 RapidOCR 一致） */
    private static String[] chars;
    private static boolean loaded;
    /** 用来读 assets 里的模型与字典；只存 ApplicationContext 的 AssetManager，不持有 Activity */
    private static AssetManager assets;

    private OnnxOcr() {}

    /** 识别一张图，返回按阅读顺序排好的文字行（坐标是原图像素）。 */
    public static synchronized List<OcrLine> recognize(Bitmap src) throws Exception {
        ensureLoaded();
        if (src == null || src.isRecycled()) return Collections.emptyList();
        final int W0 = src.getWidth();
        final int H0 = src.getHeight();
        if (W0 < 16 || H0 < 16) return Collections.emptyList();

        /* ---------- 1. 检测 ---------- */
        final int side = Math.max(W0, H0);
        float scale = 1f;
        if (side > DET_MAX_SIDE) {
            scale = DET_MAX_SIDE / (float) side;
        } else if (side < DET_MIN_SIDE) {
            scale = Math.min(2.0f, DET_MIN_SIDE / (float) side);
        }
        int nw = Math.max(32, Math.round(W0 * scale / 32f) * 32);
        int nh = Math.max(32, Math.round(H0 * scale / 32f) * 32);

        Bitmap detBmp = Bitmap.createScaledBitmap(src, nw, nh, true);
        float[] detInput = toCHW(detBmp, nw, nh, nw);
        if (detBmp != src) detBmp.recycle();

        float[] prob;
        int ph, pw;
        long[] detShape = {1, 3, nh, nw};
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(detInput), detShape);
             OrtSession.Result res = det.run(Collections.singletonMap("x", in))) {
            OnnxTensor out = (OnnxTensor) res.get(0);
            long[] os = out.getInfo().getShape();
            ph = (int) os[os.length - 2];
            pw = (int) os[os.length - 1];
            prob = new float[ph * pw];
            out.getFloatBuffer().get(prob);
        }
        detInput = null;

        List<Box> boxes = postProcess(prob, ph, pw);
        if (boxes.isEmpty()) return Collections.emptyList();

        /* ---------- 2. 逐行裁剪 + 识别 ---------- */
        final float sx = W0 / (float) nw;
        final float sy = H0 / (float) nh;
        List<OcrLine> lines = new ArrayList<>(boxes.size());
        for (Box b : boxes) {
            int bw = b.x1 - b.x0;
            int bh = b.y1 - b.y0;
            if (bw < 4 || bh < 4) continue;

            // 映射回原图，四周各留一点边，别把笔画边缘切掉
            int l = Math.max(0, (int) (b.x0 * sx - 0.10f * bw * sx));
            int t = Math.max(0, (int) (b.y0 * sy - 0.12f * bh * sy));
            int r = Math.min(W0, (int) Math.ceil(b.x1 * sx + 0.10f * bw * sx));
            int d = Math.min(H0, (int) Math.ceil(b.y1 * sy + 0.12f * bh * sy));
            if (r - l < 4 || d - t < 4) continue;

            try {
                String text = recognizeLine(src, l, t, r, d);
                if (text != null && !text.isEmpty()) {
                    lines.add(new OcrLine(text, l, t, r, d));
                }
            } catch (Throwable ignored) {
                // 某一小行失败不影响其余行
            }
        }
        return lines;
    }

    /** Activity 销毁时释放模型占用的内存；下次识别会重新加载 */
    public static synchronized void close() {
        if (det != null) {
            try {
                det.close();
            } catch (Throwable ignored) {
            }
            det = null;
        }
        if (rec != null) {
            try {
                rec.close();
            } catch (Throwable ignored) {
            }
            rec = null;
        }
        chars = null;
        loaded = false;
        // env 是 OrtEnvironment 的进程级单例，不能 close，留着下次复用
    }

    /* ==================== 加载 ==================== */

    /** 使用前登记一次 Context（只取 assets，不持有 Activity） */
    public static synchronized void init(Context ctx) {
        if (assets == null && ctx != null) {
            assets = ctx.getApplicationContext().getAssets();
        }
    }

    /** 启动后在后台把模型加载好，第一次拍照就不用多等 */
    public static synchronized void warmup(Context ctx) throws Exception {
        init(ctx);
        ensureLoaded();
    }

    private static void ensureLoaded() throws Exception {
        if (loaded) return;
        if (assets == null) throw new Exception("识别引擎还没初始化");
        try {
            env = OrtEnvironment.getEnvironment();
            byte[] detBytes = readAsset(assets, DET_MODEL);
            byte[] recBytes = readAsset(assets, REC_MODEL);
            try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                int cores = Runtime.getRuntime().availableProcessors();
                opts.setIntraOpNumThreads(Math.max(1, Math.min(4, cores)));
                det = env.createSession(detBytes, opts);
                rec = env.createSession(recBytes, opts);
            }
            loadChars(assets);
            loaded = true;
        } catch (Throwable t) {
            // 半途失败把已经建好的 session 还回去，下次还能重试
            closeQuietly();
            if (t instanceof Exception) throw (Exception) t;
            throw new Exception(t.toString());
        }
    }

    private static byte[] readAsset(AssetManager am, String path) throws Exception {
        try (InputStream in = am.open(path);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void loadChars(AssetManager am) throws Exception {
        List<String> keys = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(am.open(KEYS_FILE), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                keys.add(line);
            }
        }
        if (keys.isEmpty()) throw new Exception("字符表为空");
        chars = buildChars(keys);
    }

    /** 把字典文件的行变成 CTC 字符表：第 0 位 blank，1..N 是字典，最后补空格 */
    static String[] buildChars(List<String> keys) {
        String[] out = new String[keys.size() + 2];
        out[0] = null;
        for (int i = 0; i < keys.size(); i++) out[i + 1] = keys.get(i);
        out[out.length - 1] = " ";
        return out;
    }

    private static void closeQuietly() {
        close();
    }

    /* ==================== 检测后处理 ==================== */

    /** det 坐标下的一个文本框 */
    static final class Box {
        final int x0, y0, x1, y1;
        final double score;

        Box(int x0, int y0, int x1, int y1, double score) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            this.score = score;
        }
    }

    /**
     * 概率图 → 文本框。
     * 先按 0.3 二值化，再做 2x2 膨胀把相邻笔画粘起来，然后取连通域外接矩形。
     * 不用旋转矩形：单据照片基本都是横平竖直的，轴对齐矩形实现简单、不会翻车。
     */
    static List<Box> postProcess(float[] prob, int h, int w) {
        final int n = h * w;
        boolean[] mask = new boolean[n];
        for (int i = 0; i < n; i++) mask[i] = prob[i] > DET_THRESH;

        boolean[] dil = new boolean[n];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int i = row + x;
                boolean v = mask[i];
                if (!v && y > 0) v = mask[i - w];
                if (!v && x > 0) v = mask[i - 1];
                if (!v && y > 0 && x > 0) v = mask[i - w - 1];
                dil[i] = v;
            }
        }

        boolean[] seen = new boolean[n];
        int[] queue = new int[n];
        List<Box> boxes = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int start = row + x;
                if (!dil[start] || seen[start]) continue;

                int head = 0, tail = 0;
                queue[tail++] = start;
                seen[start] = true;
                int x0 = x, x1 = x, y0 = y, y1 = y, count = 0;
                double sum = 0;

                while (head < tail) {
                    int cur = queue[head++];
                    int cy = cur / w;
                    int cx = cur - cy * w;
                    count++;
                    sum += prob[cur];
                    if (cx < x0) x0 = cx;
                    if (cx > x1) x1 = cx;
                    if (cy < y0) y0 = cy;
                    if (cy > y1) y1 = cy;

                    if (cx > 0) {
                        int nb = cur - 1;
                        if (dil[nb] && !seen[nb]) {
                            seen[nb] = true;
                            queue[tail++] = nb;
                        }
                    }
                    if (cx + 1 < w) {
                        int nb = cur + 1;
                        if (dil[nb] && !seen[nb]) {
                            seen[nb] = true;
                            queue[tail++] = nb;
                        }
                    }
                    if (cy > 0) {
                        int nb = cur - w;
                        if (dil[nb] && !seen[nb]) {
                            seen[nb] = true;
                            queue[tail++] = nb;
                        }
                    }
                    if (cy + 1 < h) {
                        int nb = cur + w;
                        if (dil[nb] && !seen[nb]) {
                            seen[nb] = true;
                            queue[tail++] = nb;
                        }
                    }
                }

                if (count < 4) continue;
                double score = sum / count;
                if (score < BOX_THRESH) continue;
                boxes.add(new Box(x0, y0, x1 + 1, y1 + 1, score));
            }
        }

        Collections.sort(boxes, new Comparator<Box>() {
            @Override
            public int compare(Box a, Box b) {
                int ca = a.y0 + a.y1;
                int cb = b.y0 + b.y1;
                if (ca != cb) return ca < cb ? -1 : 1;
                return a.x0 < b.x0 ? -1 : (a.x0 == b.x0 ? 0 : 1);
            }
        });
        return boxes;
    }

    /* ==================== 识别 ==================== */

    private static String recognizeLine(Bitmap src, int l, int t, int r, int d) throws Exception {
        int cw = r - l;
        int ch = d - t;
        Bitmap crop = Bitmap.createBitmap(src, l, t, cw, ch);

        int rw = (int) Math.ceil(cw * (double) REC_H / ch);
        rw = Math.max(16, Math.min(REC_MAX_W, rw));
        Bitmap scaled = Bitmap.createScaledBitmap(crop, rw, REC_H, true);
        if (scaled != crop) crop.recycle();

        int padW = Math.max(REC_MIN_W, rw);
        float[] input = toCHW(scaled, rw, REC_H, padW);
        if (scaled != src) scaled.recycle();

        long[] shape = {1, 3, REC_H, padW};
        RecResult rr;
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape);
             OrtSession.Result res = rec.run(Collections.singletonMap("x", in))) {
            OnnxTensor out = (OnnxTensor) res.get(0);
            long[] os = out.getInfo().getShape();
            int T = (int) os[1];
            int C = (int) os[2];
            float[] probs = new float[T * C];
            out.getFloatBuffer().get(probs);
            rr = ctcDecode(probs, T, C, chars);
        }

        if (rr == null || rr.text.isEmpty() || rr.score < TEXT_SCORE) return null;
        return rr.text;
    }

    static final class RecResult {
        final String text;
        final float score;

        RecResult(String text, float score) {
            this.text = text;
            this.score = score;
        }
    }

    /**
     * CTC 贪心解码：每个时间步取概率最大的类别，去掉 blank 与连续重复。
     * 输出的类别 0 是 blank，1..N 是字符表，最后一个是空格。
     */
    static RecResult ctcDecode(float[] probs, int T, int C, String[] chars) {
        StringBuilder sb = new StringBuilder();
        double sum = 0;
        int hit = 0;
        int prev = -1;
        for (int t = 0; t < T; t++) {
            int base = t * C;
            int best = 0;
            float bestV = probs[base];
            for (int c = 1; c < C; c++) {
                float v = probs[base + c];
                if (v > bestV) {
                    bestV = v;
                    best = c;
                }
            }
            if (best != 0 && best != prev) {
                String s = (best < chars.length) ? chars[best] : null;
                if (s != null) {
                    sb.append(s);
                    sum += bestV;
                    hit++;
                }
            }
            prev = best;
        }
        if (hit == 0) return new RecResult("", 0f);
        return new RecResult(sb.toString(), (float) (sum / hit));
    }

    /* ==================== 像素预处理 ==================== */

    /**
     * Bitmap → 模型输入：BGR、归一化到 [-1,1]、NCHW。
     * 与 PaddleOCR 一致（OpenCV 读进来是 BGR），列方向只在 x < w 的区域填值，
     * 右侧补 0（归一化后 0 相当于中灰，模型会忽略 padding）。
     */
    private static float[] toCHW(Bitmap bmp, int w, int h, int padW) {
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        return toCHW(px, w, h, padW);
    }

    /** 纯数组版本，方便单元测试核对通道顺序与归一化 */
    static float[] toCHW(int[] px, int w, int h, int padW) {
        int plane = h * padW;
        float[] out = new float[3 * plane];
        final float inv = 1f / 127.5f;
        for (int y = 0; y < h; y++) {
            int srow = y * w;
            int drow = y * padW;
            for (int x = 0; x < w; x++) {
                int p = px[srow + x];
                int di = drow + x;
                out[di] = ((p & 0xFF) * inv) - 1f;
                out[plane + di] = (((p >> 8) & 0xFF) * inv) - 1f;
                out[2 * plane + di] = (((p >> 16) & 0xFF) * inv) - 1f;
            }
        }
        return out;
    }
}
