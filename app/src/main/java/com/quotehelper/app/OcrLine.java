package com.quotehelper.app;

/** 本地 OCR 识别出的一行文字，带位置信息。 */
public class OcrLine {
    public final String text;
    public final int left;
    public final int top;
    public final int right;
    public final int bottom;

    public OcrLine(String text, int left, int top, int right, int bottom) {
        this.text = text == null ? "" : text;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }
}
