package com.quotehelper.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 界面小工具。
 *
 * 整个 App 不用 XML 布局，全部用代码搭。原先这些搭积木的方法散在 MainActivity 里，
 * 和业务逻辑混在一千七百行里；搬到这里之后，MainActivity 只剩下「哪个页面放什么」。
 *
 * 这里只管长相，不含任何业务判断。
 */
public final class Ui {

    public static final int INK = 0xFF111111;
    public static final int GREY = 0xFF666666;
    public static final int PRIMARY = 0xFF1F63D6;
    public static final int GREEN = 0xFF15803D;
    public static final int LINE = 0xFFE5E5E5;
    public static final int BG = 0xFFFFFFFF;
    public static final int SOFT = 0xFFEAF1FF;
    public static final int WARN = 0xFFC2410C;

    private final Context ctx;

    public Ui(Context c) {
        ctx = c;
    }

    public int dp(float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** 居中的文字；返回的 TextView 还能继续调 gravity / padding */
    public TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** 靠左的粗体标题 */
    public TextView title(String text, float size) {
        TextView t = tv(text, size, INK, true);
        t.setGravity(Gravity.LEFT);
        return t;
    }

    /**
     * 一个按钮。
     *
     * @param bgColor    0 = 白底描边；非 0 = 实心底
     * @param strokeColor 描边颜色，0 表示用默认的浅灰
     */
    public TextView action(String text, float size, int color, int bgColor, int strokeColor) {
        TextView t = tv(text, size, color, true);
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        if (bgColor == 0) {
            t.setBackground(round(Color.WHITE, dp(14), strokeColor == 0 ? LINE : strokeColor, dp(2)));
        } else {
            t.setBackground(round(bgColor, dp(14), 0, 0));
        }
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    /** 表格里的一个格子：按权重分宽度 */
    public TextView cell(String s, float size, int color, boolean bold, float weight, int gravity) {
        TextView t = tv(s, size, color, bold);
        t.setGravity(gravity);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return t;
    }

    /** 靠左的小灰字，用作输入框上方的说明 */
    public TextView label(String s) {
        TextView t = tv(s, 16, GREY, false);
        t.setGravity(Gravity.LEFT);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    /** 单行输入框 */
    public EditText field(String value, int variation) {
        EditText e = new EditText(ctx);
        e.setText(value);
        e.setTextSize(17);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        return e;
    }

    /** 数字输入框：浅色圆角底，数字居中 */
    public EditText numberInput(double value) {
        EditText e = new EditText(ctx);
        e.setText(trimNum(value));
        e.setTextSize(30);
        e.setGravity(Gravity.CENTER);
        e.setSingleLine(true);
        e.setBackground(round(0xFFF8F7F3, dp(14), LINE, dp(2)));
        return e;
    }

    public GradientDrawable round(int fill, int radius, int stroke, int strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(strokeWidth, stroke);
        return d;
    }

    public int selectableBg() {
        TypedValue out = new TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            return out.resourceId;
        }
        return 0;
    }

    /** 一条细分隔线 */
    public View divider() {
        View v = new View(ctx);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    /* ---------------- 数字的显示方式 ---------------- */

    /** 整数不带小数点，小数保留两位：10 → "10"，1.5 → "1.50" */
    public static String trimNum(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        return String.format(java.util.Locale.US, "%.2f", v);
    }

    public static String fmt(double v) {
        return trimNum(v);
    }
}
