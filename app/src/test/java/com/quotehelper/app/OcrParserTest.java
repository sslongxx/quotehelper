package com.quotehelper.app;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class OcrParserTest {

    @Test
    public void parsesModelJsonWithFence() {
        String content = "```json\n{\"items\":[{\"name\":\"A\",\"price\":100,\"qty\":2},"
                + "{\"name\":\"B\",\"price\":\"50元\",\"qty\":\"4\"}]}\n```";
        List<QuoteItem> items = OcrParser.parseModelJson(content);
        assertEquals(2, items.size());
        assertEquals("A", items.get(0).name);
        assertEquals(100, items.get(0).price, 0.001);
        assertEquals(2, items.get(0).qty, 0.001);
        assertEquals(50, items.get(1).price, 0.001);
        assertEquals(4, items.get(1).qty, 0.001);
    }

    @Test
    public void parsesModelJsonWithChineseKeys() {
        String content = "{\"items\":[{\"品名\":\"C\",\"单价\":500,\"数量\":1}]}";
        List<QuoteItem> items = OcrParser.parseModelJson(content);
        assertEquals(1, items.size());
        assertEquals("C", items.get(0).name);
        assertEquals(500, items.get(0).price, 0.001);
        assertEquals(1, items.get(0).qty, 0.001);
    }

    @Test
    public void parsesTopLevelArrayInFence() {
        // 这是真机上实际遇到的一种：模型直接返回数组，还包了代码块
        String content = "```json\n[\n"
                + "  {\"name\": \"螺丝\", \"price\": 10, \"qty\": 2},\n"
                + "  {\"name\": \"角钢\", \"price\": 5, \"qty\": 4}\n"
                + "]\n```";
        List<QuoteItem> items = OcrParser.parseModelJson(content);
        assertEquals(2, items.size());
        assertEquals("螺丝", items.get(0).name);
        assertEquals(10, items.get(0).price, 0.001);
        assertEquals(2, items.get(0).qty, 0.001);
        assertEquals("角钢", items.get(1).name);
        assertEquals(4, items.get(1).qty, 0.001);
    }

    @Test
    public void parsesArrayOfArrays() {
        String content = "[[\"螺丝\",10,2],[\"角钢\",\"5\",\"4\"]]";
        List<QuoteItem> items = OcrParser.parseModelJson(content);
        assertEquals(2, items.size());
        assertEquals("螺丝", items.get(0).name);
        assertEquals(2, items.get(0).qty, 0.001);
        assertEquals(5, items.get(1).price, 0.001);
    }

    @Test
    public void parsesDataKeyAndSkipsSummaryRow() {
        String content = "{\"data\":[{\"名称\":\"螺丝\",\"单价\":10,\"数量\":2},"
                + "{\"名称\":\"合计\",\"单价\":20,\"数量\":1}]}";
        List<QuoteItem> items = OcrParser.parseModelJson(content);
        assertEquals(1, items.size());
        assertEquals("螺丝", items.get(0).name);
    }

    @Test
    public void parsesOcrLines() {
        List<OcrLine> lines = new ArrayList<>(Arrays.asList(
                new OcrLine("报价表", 0, 0, 10, 10),
                new OcrLine("品名 单价 数量 合计", 0, 0, 10, 10),
                new OcrLine("A 100元 2 200", 0, 0, 10, 10),
                new OcrLine("B 50 4 200", 0, 0, 10, 10),
                new OcrLine("C 500 1 500", 0, 0, 10, 10),
                new OcrLine("总计 900元", 0, 0, 10, 10),
                new OcrLine("A4纸 100 2 200", 0, 0, 10, 10)
        ));

        List<QuoteItem> items = OcrParser.parseLines(lines);
        assertEquals(4, items.size());

        assertEquals("A", items.get(0).name);
        assertEquals(100, items.get(0).price, 0.001);
        assertEquals(2, items.get(0).qty, 0.001);

        assertEquals("B", items.get(1).name);
        assertEquals(50, items.get(1).price, 0.001);
        assertEquals(4, items.get(1).qty, 0.001);

        assertEquals("A4纸", items.get(3).name);
        assertEquals(100, items.get(3).price, 0.001);
        assertEquals(2, items.get(3).qty, 0.001);
    }

    @Test
    public void ignoresLinesWithoutEnoughNumbers() {
        List<OcrLine> lines = new ArrayList<>(Arrays.asList(
                new OcrLine("这是一张单子", 0, 0, 10, 10),
                new OcrLine("2", 0, 0, 10, 10)
        ));
        assertEquals(0, OcrParser.parseLines(lines).size());
    }

    /* ---------- 本地识别增强后的用例 ---------- */

    @Test
    public void mergesColumnsIntoSingleRow() {
        // 真机上 ML Kit 常把同一行的四列拆成四块，纵向略有错位
        List<OcrLine> raw = new ArrayList<>(Arrays.asList(
                new OcrLine("螺丝", 20, 100, 90, 130),
                new OcrLine("10", 300, 104, 340, 132),
                new OcrLine("2", 480, 98, 505, 126),
                new OcrLine("20", 620, 106, 670, 134),
                new OcrLine("角钢", 20, 200, 90, 230),
                new OcrLine("5", 300, 202, 330, 230),
                new OcrLine("4", 480, 198, 505, 226)
        ));
        List<OcrLine> rows = LocalOcr.mergeRows(raw);
        assertEquals(2, rows.size());
        assertEquals("螺丝 10 2 20", rows.get(0).text);
        assertEquals("角钢 5 4", rows.get(1).text);

        List<QuoteItem> items = OcrParser.parseLines(rows);
        assertEquals(2, items.size());
        assertEquals("螺丝", items.get(0).name);
        assertEquals(10, items.get(0).price, 0.001);
        assertEquals(2, items.get(0).qty, 0.001);
        assertEquals("角钢", items.get(1).name);
        assertEquals(4, items.get(1).qty, 0.001);
    }

    @Test
    public void parsesCommaSeparatedColumns() {
        // 手写时常用逗号分隔列，不能把逗号删掉当成一个数字
        QuoteItem it = OcrParser.parseLine("螺丝,10,2,20");
        assertEquals("螺丝", it.name);
        assertEquals(10, it.price, 0.001);
        assertEquals(2, it.qty, 0.001);
    }

    @Test
    public void parsesFullWidthDigits() {
        QuoteItem it = OcrParser.parseLine("角钢　１０　２　２０");
        assertEquals("角钢", it.name);
        assertEquals(10, it.price, 0.001);
        assertEquals(2, it.qty, 0.001);
    }

    @Test
    public void parsesChineseQuantity() {
        QuoteItem it = OcrParser.parseLine("螺丝 10元 两个");
        assertEquals("螺丝", it.name);
        assertEquals(10, it.price, 0.001);
        assertEquals(2, it.qty, 0.001);

        QuoteItem two = OcrParser.parseLine("螺母 5元 十二个");
        assertEquals(5, two.price, 0.001);
        assertEquals(12, two.qty, 0.001);
    }

    @Test
    public void keepsModelNumberInName() {
        // 名字里带数字（M8）时，不能把 8 当单价
        QuoteItem it = OcrParser.parseLine("M8螺栓 10 2");
        assertEquals("M8螺栓", it.name);
        assertEquals(10, it.price, 0.001);
        assertEquals(2, it.qty, 0.001);
    }

    @Test
    public void dropsPhoneNumberAndDateLines() {
        assertEquals(null, OcrParser.parseLine("电话 13800138000"));
        assertEquals(null, OcrParser.parseLine("2026-12-13 12:30"));
    }

    @Test
    public void keepsDecimalQuantity() {
        // 「1.5 米」早先会被取整成 2，金额凭空多出三分之一
        QuoteItem it = OcrParser.parseLine("钢管 20 1.5 30");
        assertEquals("钢管", it.name);
        assertEquals(20, it.price, 0.001);
        assertEquals(1.5, it.qty, 0.001);
        assertEquals(30, it.amount(), 0.001);

        QuoteItem byModel = OcrParser.parseModelJson(
                "{\"items\":[{\"name\":\"钢管\",\"price\":20,\"qty\":1.5}]}").get(0);
        assertEquals(1.5, byModel.qty, 0.001);
        assertEquals(30, byModel.amount(), 0.001);
    }

    @Test
    public void singleLatinNoiseRowIsTreatedAsUnreadable() {
        // 真机截图里出现过：整张单只认出一个 "lw2b"，界面却显示 3元 × 3 = 9元
        List<QuoteItem> noise = new ArrayList<>();
        noise.add(new QuoteItem("lw2b", 3, 3));
        assertEquals(true, OcrParser.looksUnreadable(noise));

        // 正常的一行单据不该被误杀
        List<QuoteItem> one = new ArrayList<>();
        one.add(new QuoteItem("水泥", 25, 2));
        assertEquals(false, OcrParser.looksUnreadable(one));

        // 多行结果一律放行
        List<QuoteItem> many = new ArrayList<>();
        many.add(new QuoteItem("a", 1, 1));
        many.add(new QuoteItem("b", 2, 2));
        assertEquals(false, OcrParser.looksUnreadable(many));

        assertEquals(true, OcrParser.looksUnreadable(new ArrayList<>()));
    }
}
