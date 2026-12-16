package com.quotehelper.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** 离线 OCR 的纯计算部分：检测后处理、CTC 解码、像素归一化。 */
public class OnnxOcrTest {

    @Test
    public void postProcessFindsBoxesAndFiltersNoise() {
        int w = 100, h = 100;
        float[] prob = new float[w * h];

        // 两个真文本框
        fill(prob, w, 10, 10, 50, 30, 0.9f);
        fill(prob, w, 10, 60, 40, 80, 0.9f);
        // 低于二值化阈值的噪声（0.25 < 0.3）
        fill(prob, w, 70, 10, 90, 20, 0.25f);
        // 过高阈值但平均置信度不够（0.4 < 0.5）
        fill(prob, w, 70, 60, 90, 70, 0.4f);

        List<OnnxOcr.Box> boxes = OnnxOcr.postProcess(prob, h, w);
        assertEquals(2, boxes.size());

        OnnxOcr.Box first = boxes.get(0);
        assertEquals(10, first.x0);
        assertEquals(10, first.y0);
        // 2x2 膨胀会让右、下各多出一像素
        assertEquals(52, first.x1);
        assertEquals(32, first.y1);
        assertTrue(first.score > 0.8);

        OnnxOcr.Box second = boxes.get(1);
        assertEquals(10, second.x0);
        assertEquals(60, second.y0);
        assertEquals(42, second.x1);
        assertEquals(82, second.y1);
    }

    @Test
    public void postProcessSortsByRowThenColumn() {
        int w = 200, h = 100;
        float[] prob = new float[w * h];
        // 同一行的两个框：右边的先写进数组，排序后应在后
        fill(prob, w, 120, 10, 180, 30, 0.9f);
        fill(prob, w, 10, 10, 70, 30, 0.9f);
        // 下一行
        fill(prob, w, 10, 60, 70, 80, 0.9f);

        List<OnnxOcr.Box> boxes = OnnxOcr.postProcess(prob, h, w);
        assertEquals(3, boxes.size());
        assertEquals(10, boxes.get(0).x0);
        assertEquals(120, boxes.get(1).x0);
        assertEquals(60, boxes.get(2).y0);
    }

    @Test
    public void decodesCtcWithBlankAndRepeats() {
        String[] chars = OnnxOcr.buildChars(Arrays.asList("a", "b", "c"));
        // index: 0=blank, 1=a, 2=b, 3=c, 4=space
        // t0:a  t1:a(重复)  t2:blank  t3:b
        float[][] steps = {
                {0.1f, 0.8f, 0.05f, 0.03f, 0.02f},
                {0.1f, 0.9f, 0.05f, 0.03f, 0.02f},
                {0.7f, 0.1f, 0.1f, 0.05f, 0.05f},
                {0.1f, 0.05f, 0.8f, 0.03f, 0.02f},
        };
        float[] probs = flatten(steps);
        OnnxOcr.RecResult r = OnnxOcr.ctcDecode(probs, steps.length, 5, chars);
        assertEquals("ab", r.text);
        assertEquals((0.8f + 0.8f) / 2f, r.score, 0.001f);
    }

    @Test
    public void decodesSpaceAtLastIndex() {
        String[] chars = OnnxOcr.buildChars(Arrays.asList("你", "好"));
        // index: 0=blank, 1=你, 2=好, 3=space
        float[] probs = {
                0.05f, 0.9f, 0.02f, 0.03f,
                0.02f, 0.05f, 0.9f, 0.03f,
                0.05f, 0.05f, 0.05f, 0.85f,
                0.05f, 0.9f, 0.02f, 0.03f,
        };
        OnnxOcr.RecResult r = OnnxOcr.ctcDecode(probs, 4, 4, chars);
        assertEquals("你好 你", r.text);
    }

    @Test
    public void emptyProbGivesEmptyText() {
        String[] chars = OnnxOcr.buildChars(Arrays.asList("a"));
        float[] probs = {1f, 0f, 0f};
        OnnxOcr.RecResult r = OnnxOcr.ctcDecode(probs, 1, 3, chars);
        assertEquals("", r.text);
    }

    @Test
    public void bgrOrderAndPaddingAreCorrect() {
        // 两个像素：一个蓝偏红，一个白；padW=4 表示右侧补两列 0
        int[] px = {0xFF102030, 0xFFFFFFFF};
        float[] out = OnnxOcr.toCHW(px, 2, 1, 4);
        int plane = 4;
        assertEquals(3 * plane, out.length);

        float inv = 1f / 127.5f;
        // 第 0 通道是 B
        assertEquals(0x30 * inv - 1f, out[0], 0.0001f);
        assertEquals(0x20 * inv - 1f, out[plane + 0], 0.0001f);
        assertEquals(0x10 * inv - 1f, out[2 * plane + 0], 0.0001f);
        // 第二个像素
        assertEquals(1f, out[1], 0.0001f);
        assertEquals(1f, out[plane + 1], 0.0001f);
        assertEquals(1f, out[2 * plane + 1], 0.0001f);
        // padding 区是 0
        assertEquals(0f, out[2], 0.0001f);
        assertEquals(0f, out[plane + 3], 0.0001f);
        assertEquals(0f, out[2 * plane + 3], 0.0001f);
    }

    @Test
    public void buildCharsInsertsBlankAndTrailingSpace() {
        String[] chars = OnnxOcr.buildChars(Arrays.asList("a", "b"));
        assertEquals(4, chars.length);
        assertEquals(null, chars[0]);
        assertEquals("a", chars[1]);
        assertEquals("b", chars[2]);
        assertEquals(" ", chars[3]);
    }

    private static void fill(float[] prob, int w, int x0, int y0, int x1, int y1, float v) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                prob[y * w + x] = v;
            }
        }
    }

    private static float[] flatten(float[][] steps) {
        int c = steps[0].length;
        float[] out = new float[steps.length * c];
        for (int t = 0; t < steps.length; t++) {
            System.arraycopy(steps[t], 0, out, t * c, c);
        }
        return out;
    }
}
