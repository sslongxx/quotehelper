package com.quotehelper.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

/**
 * 设置页“测试”用的样张：程序画一张小报价单，不用拍照也能验证接口通不通。
 */
public final class SampleImage {

    private SampleImage() {}

    public static Bitmap make() {
        int w = 820;
        int h = 460;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF111111);
        p.setTextAlign(Paint.Align.CENTER);

        p.setTextSize(44);
        c.drawText("报 价 单", w / 2f, 66, p);

        float[] edges = {40, 265, 470, 610, w - 40};
        float[] colX = {(edges[0] + edges[1]) / 2, (edges[1] + edges[2]) / 2,
                (edges[2] + edges[3]) / 2, (edges[3] + edges[4]) / 2};

        Paint line = new Paint();
        line.setColor(0xFF999999);
        line.setStrokeWidth(2);
        c.drawLine(40, 96, w - 40, 96, line);
        c.drawLine(40, 172, w - 40, 172, line);
        c.drawLine(40, 420, w - 40, 420, line);
        for (float x : edges) c.drawLine(x, 96, x, 420, line);

        p.setTextSize(32);
        String[] head = {"品名", "单价", "数量", "合计"};
        for (int i = 0; i < head.length; i++) c.drawText(head[i], colX[i], 146, p);

        String[][] rows = {
                {"螺丝", "10", "2", "20"},
                {"角钢", "5", "4", "20"},
                {"总计", "", "", "40"},
        };
        float[] baseY = {238, 322, 400};
        for (int r = 0; r < rows.length; r++) {
            for (int i = 0; i < 4; i++) c.drawText(rows[r][i], colX[i], baseY[r], p);
        }
        return bmp;
    }
}
