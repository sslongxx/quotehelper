package com.quotehelper.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把两种识别结果统一成 List<QuoteItem>：
 * 1) 在线 AI 返回的 JSON
 * 2) 本地 OCR 的逐行文字
 *
 * 只负责“认字”，不负责算术。
 */
public final class OcrParser {

    private static final Pattern NUM = Pattern.compile("\\d+(?:\\.\\d+)?");

    /** “三个”“十件”这种，只在后面跟着单位时才算数量，避免把“三角铁”当成 3 */
    private static final Pattern CN_QTY = Pattern.compile(
            "([一二两三四五六七八九十半]{1,3})\\s*(个|件|只|支|箱|包|根|米|套|张|块|斤|条|把|卷|桶|袋|瓶|盒|捆)");

    private static final String CN_DIGITS = "零一二三四五六七八九";

    private OcrParser() {}

    /* ---------------- 在线 AI：解析 JSON ---------------- */

    /**
     * 模型给什么形状都得接住。实测常见三种：
     * 1) {"items":[{...}]}
     * 2) [{...},{...}]            ← 很常见，模型爱直接给数组
     * 3) [["螺丝",10,2], ...]     ← 有的模型给二维数组
     * 外面包 ```json 代码块也算正常。
     */
    public static List<QuoteItem> parseModelJson(String content) {
        List<QuoteItem> out = new ArrayList<>();
        if (content == null) return out;

        String s = stripFence(content).trim();
        if (s.isEmpty()) return out;

        int oi = s.indexOf('{');
        int ai = s.indexOf('[');

        // 先看第一个出现的括号是什么，按那个形状解析
        if (ai >= 0 && (oi < 0 || ai < oi)) {
            JSONArray arr = readArray(s);
            if (arr != null) return fromArray(arr);
        }

        JSONObject obj = readObject(s);
        if (obj != null) {
            JSONArray arr = pickArray(obj);
            if (arr != null) return fromArray(arr);
            QuoteItem one = toItem(obj);
            if (one != null) out.add(one);
            return out;
        }

        // 对象解析失败，再拿数组兜一次
        JSONArray arr = readArray(s);
        if (arr != null) return fromArray(arr);

        return out;
    }

    private static String stripFence(String s) {
        return s.replace("```json", " ").replace("```JSON", " ").replace("```", " ");
    }

    private static JSONObject readObject(String s) {
        int a = s.indexOf('{');
        int b = s.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            return new JSONObject(s.substring(a, b + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONArray readArray(String s) {
        int a = s.indexOf('[');
        int b = s.lastIndexOf(']');
        if (a < 0 || b <= a) return null;
        try {
            return new JSONArray(s.substring(a, b + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONArray pickArray(JSONObject o) {
        String[] keys = {"items", "list", "rows", "data", "明细", "表格", "result", "records"};
        for (String k : keys) {
            JSONArray a = o.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static List<QuoteItem> fromArray(JSONArray arr) {
        List<QuoteItem> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            Object o = arr.opt(i);
            if (o instanceof JSONObject) {
                QuoteItem it = toItem((JSONObject) o);
                if (it != null) out.add(it);
            } else if (o instanceof JSONArray) {
                JSONArray row = (JSONArray) o;
                if (row.length() >= 3) {
                    QuoteItem it = toItem(row.optString(0, ""), row.opt(1), row.opt(2));
                    if (it != null) out.add(it);
                }
            }
        }
        return out;
    }

    private static QuoteItem toItem(JSONObject o) {
        String name = firstString(o, "name", "品名", "名称", "item", "商品", "项目");
        Object price = firstObject(o, "price", "单价", "unitPrice", "unit_price", "价格");
        Object qty = firstObject(o, "qty", "quantity", "数量", "count", "件数");
        return toItem(name, price, qty);
    }

    private static QuoteItem toItem(String name, Object price, Object qty) {
        String n = name == null ? "" : name.trim();
        double p = parseNumber(price);
        double q = parseNumber(qty);

        if (n.isEmpty() && p == 0 && q == 0) return null;      // 空行
        if (isSummary(n)) return null;                          // 总计/合计行
        if (n.isEmpty()) n = "—";

        return new QuoteItem(n, p, q);
    }

    private static boolean isSummary(String name) {
        return name.contains("总计") || name.contains("合计")
                || name.contains("小计") || name.contains("共计");
    }

    private static String firstString(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && !v.trim().isEmpty() && !"null".equals(v)) return v.trim();
        }
        return "";
    }

    private static Object firstObject(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.has(k)) return o.opt(k);
        }
        return null;
    }

    /* ---------------- 本地 OCR：逐行解析 ---------------- */

    public static List<QuoteItem> parseLines(List<OcrLine> lines) {
        List<QuoteItem> out = new ArrayList<>();
        if (lines == null) return out;

        for (OcrLine line : lines) {
            if (line == null) continue;
            QuoteItem it = parseLine(line.text);
            if (it != null) out.add(it);
        }
        return out;
    }

    /** 解析一行文字；认不出明细就返回 null。抽出来是为了能单独测。 */
    public static QuoteItem parseLine(String raw) {
        if (raw == null) return null;

        String t = normalize(raw).trim();
        if (t.length() < 2) return null;
        if (isHeader(t) || isNoise(t)) return null;

        List<Num> ns = numbers(t);
        if (ns.isEmpty()) return null;

        // 数量常常写成中文：×三个、共十件
        CnQty cn = cnQuantityAt(t);

        double price;
        double qty;
        int nameEnd;

        if (ns.size() >= 3) {
            double p = ns.get(ns.size() - 3).value;
            double q = ns.get(ns.size() - 2).value;
            double tot = ns.get(ns.size() - 1).value;
            // 优先相信“单价 × 数量 ≈ 合计”这一行
            if (q > 0 && tot > 0 && near(p * q, tot)) {
                price = p;
                qty = q;
                nameEnd = ns.get(ns.size() - 3).start;
            } else if (ns.size() == 3) {
                // 标准三列就是“单价 数量 合计”，合计认错时不能把数量当单价
                price = ns.get(0).value;
                qty = ns.get(1).value;
                nameEnd = ns.get(0).start;
            } else {
                price = ns.get(ns.size() - 2).value;
                qty = ns.get(ns.size() - 1).value;
                nameEnd = ns.get(ns.size() - 2).start;
                if (qty <= 0 && cn != null) {
                    qty = cn.value;
                    nameEnd = ns.get(ns.size() - 1).start;
                }
            }
        } else if (ns.size() == 2) {
            Num a = ns.get(0);
            Num b = ns.get(1);
            if (a.qtyMarked && !b.qtyMarked) {
                // “水泥 3袋 45”：第一个数带单位，是数量；第二个数只能是合计，反推单价
                double derived = b.value / a.value;
                if (a.value > 0 && b.value > 0) {
                    price = round2(derived);
                    qty = a.value;
                    nameEnd = a.start;
                } else {
                    price = a.value;
                    qty = b.value;
                    nameEnd = a.start;
                }
            } else if (cn != null && a.priceMarked && near(a.value * cn.value, b.value)) {
                // “螺丝 10元 20 两个”：中文数量 + 合计对得上
                price = a.value;
                qty = cn.value;
                nameEnd = a.start;
            } else {
                price = a.value;
                qty = b.value;
                nameEnd = a.start;
                // “10元 × 两个”：第二个数是单价、量是中文数字
                if (cn != null && qty >= 100) {
                    qty = cn.value;
                    nameEnd = b.start;
                }
            }
        } else {
            if (cn == null) return null;
            Num only = ns.get(0);
            if (only.qtyMarked) return null;
            if (cn.start < only.start) {
                // “水泥 三袋 45”：中文数量在前，数字是合计，反推单价
                if (cn.value <= 0 || only.value <= 0) return null;
                price = round2(only.value / cn.value);
                qty = cn.value;
                nameEnd = cn.start;
            } else {
                price = only.value;
                qty = cn.value;
                nameEnd = only.start;
            }
        }

        if (qty <= 0) return null;
        if (price < 0) return null;

        String name = t.substring(0, Math.max(0, Math.min(nameEnd, t.length()))).trim();
        name = name.replaceAll("^[\\s:：\\-—、,，.。|]+", "");
        name = name.replaceAll("[\\s:：\\-—、,，.。|]+$", "").trim();
        name = name.replaceAll("(单价|数量|金额|合计|元)$", "").trim();
        if (name.isEmpty()) name = "—";

        return new QuoteItem(name, price, qty);
    }

    /** 数字里常见的形近字：1O -> 10、l0 -> 10；只在整段含数字时替换，避免改坏英文品名 */
    private static final Pattern CONFUSED_NUM = Pattern.compile(
            "(?<![A-Za-z])(?=[0-9OoIl|.]*[0-9])[0-9OoIl|]+(?:\\.[0-9OoIl|]+)?(?![A-Za-z])");

    /** 数字后面跟这些字，说明这个数是数量而不是单价 / 合计 */
    private static final String QTY_UNITS = "个件只支箱包根米套张斤条把卷桶袋瓶盒捆";
    /** 数字后面跟这些字，说明这个数是金额 */
    private static final String PRICE_UNITS = "元圆块";

    /** 全角转半角；逗号按列分隔处理，只有“1,000”这种才当千分位 */
    static String normalize(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '０' && ch <= '９') sb.append((char) ('0' + (ch - '０')));
            else if (ch == '．') sb.append('.');
            else if (ch == '\u3000') sb.append(' ');
            else if (ch == '，') sb.append(',');
            else sb.append(ch);
        }
        String t = sb.toString();
        t = fixConfusedNumbers(t);
        t = t.replaceAll("(?<=\\d)[,](\\d{3})(?!\\d)", "$1");
        t = t.replace(',', ' ');
        return t;
    }

    private static String fixConfusedNumbers(String t) {
        Matcher m = CONFUSED_NUM.matcher(t);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String g = m.group();
            StringBuilder fixed = new StringBuilder(g.length());
            for (int i = 0; i < g.length(); i++) {
                char c = g.charAt(i);
                if (c == 'O' || c == 'o') fixed.append('0');
                else if (c == 'I' || c == 'l' || c == '|') fixed.append('1');
                else fixed.append(c);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(fixed.toString()));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) <= Math.max(0.05, Math.abs(b) * 0.02);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static boolean isHeader(String t) {
        return t.contains("单价") || t.contains("数量") || t.contains("合计")
                || t.contains("总计") || t.contains("金额") || t.contains("报价表")
                || t.contains("品名") || t.contains("名称") || t.contains("小计")
                || t.contains("共计");
    }

    /** 电话、日期、单号这类整行数字，不是明细 */
    private static boolean isNoise(String t) {
        String digits = t.replaceAll("[^0-9]", "");
        if (digits.length() >= 11) return true;                 // 手机号
        if (t.matches(".*\\d{4}\\s*[-/年.]\\s*\\d{1,2}.*")) return true;  // 日期
        return false;
    }

    private static List<Num> numbers(String s) {
        List<Num> list = new ArrayList<>();
        Matcher m = NUM.matcher(s);
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            if (isModelNumber(s, start, end)) continue;   // M8 / A4 / 304不锈钢里的数字属于品名
            try {
                Num num = new Num(Double.parseDouble(m.group()), start, end);
                num.qtyMarked = hasUnitAfter(s, end, QTY_UNITS);
                num.priceMarked = isPriceMarked(s, start, end);
                list.add(num);
            } catch (NumberFormatException ignored) {
            }
        }
        return list;
    }

    /**
     * 判断这个数字是不是品名的一部分：
     * - 紧贴英文字母：M8、A4、8mm；
     * - 前面是空格 / 行首，后面紧跟非单位的汉字：304不锈钢、Q235钢板。
     * “螺丝10”“10元”“2个”都不算，避免把真正的数字吃掉。
     */
    private static boolean isModelNumber(String s, int start, int end) {
        if (start > 0 && isAsciiLetter(s.charAt(start - 1))) return true;
        if (end < s.length() && isAsciiLetter(s.charAt(end))) return true;
        boolean boundaryBefore = start == 0 || Character.isWhitespace(s.charAt(start - 1))
                || isPunct(s.charAt(start - 1));
        if (boundaryBefore && end < s.length()) {
            char next = s.charAt(end);
            boolean cjk = next >= 0x4E00 && next <= 0x9FFF;
            if (cjk && QTY_UNITS.indexOf(next) < 0 && PRICE_UNITS.indexOf(next) < 0
                    && "角分".indexOf(next) < 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isPunct(char c) {
        return c == '(' || c == ')' || c == '[' || c == ']' || c == '/';
    }

    private static boolean hasUnitAfter(String s, int end, String units) {
        int i = end;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return i < s.length() && units.indexOf(s.charAt(i)) >= 0;
    }

    private static boolean isPriceMarked(String s, int start, int end) {
        if (hasUnitAfter(s, end, PRICE_UNITS)) return true;
        return hasUnitAfter(s, end, "角分");
    }

    /** 找出“三个/十件”里的数字；找不到返回 null */
    static Integer cnQuantity(String t) {
        CnQty c = cnQuantityAt(t);
        return c == null ? null : c.value;
    }

    /** 同 cnQuantity，另带出现位置：用来判断中文数量写在数字前还是后 */
    static CnQty cnQuantityAt(String t) {
        Matcher m = CN_QTY.matcher(t);
        if (!m.find()) return null;
        int v = cnNumber(m.group(1));
        if (v <= 0) return null;
        CnQty c = new CnQty();
        c.value = v;
        c.start = m.start();
        return c;
    }

    static int cnNumber(String s) {
        if (s.isEmpty()) return 0;
        if (s.length() == 1) {
            char c = s.charAt(0);
            if (c == '十') return 10;
            if (c == '两' || c == '半') return c == '半' ? 1 : 2;
            int i = CN_DIGITS.indexOf(c);
            return i > 0 ? i : 0;
        }
        int shi = s.indexOf('十');
        if (shi >= 0) {
            int high = shi == 0 ? 1 : CN_DIGITS.indexOf(s.charAt(shi - 1));
            int low = 0;
            if (shi + 1 < s.length()) {
                int li = CN_DIGITS.indexOf(s.charAt(shi + 1));
                low = Math.max(0, li);
                if (s.charAt(shi + 1) == '半') low = 0;
            }
            return high * 10 + low;
        }
        return 0;
    }

    private static double parseNumber(Object o) {
        if (o == null || o == JSONObject.NULL) return 0;
        if (o instanceof Number) return ((Number) o).doubleValue();
        String s = String.valueOf(o).replace(",", "").replace("，", "").trim();
        Matcher m = NUM.matcher(s);
        if (m.find()) {
            try {
                return Double.parseDouble(m.group());
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    /**
     * 本机识别偶尔会把一行噪声当成明细：整张单只认出一个 "lw2b"，
     * 界面上却像模像样地写着 "3元 × 3 = 9元"，点一下“都对，做表”就发出去了。
     * 这种结果比认不出来更糟，所以只认到一行、且品名里一个汉字都没有时，按没认出来处理。
     *
     * 只用于本机识别；AI 返回的结果由模型自己保证，不再加这层筛。
     */
    public static boolean looksUnreadable(List<QuoteItem> its) {
        if (its == null || its.isEmpty()) return true;
        if (its.size() > 1) return false;
        String name = its.get(0) == null ? "" : its.get(0).name;
        if (name == null) return true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return false;
        }
        return true;
    }

    private static final class Num {
        final double value;
        final int start;
        final int end;
        boolean qtyMarked;
        boolean priceMarked;

        Num(double value, int start, int end) {
            this.value = value;
            this.start = start;
            this.end = end;
        }
    }

    static final class CnQty {
        int value;
        int start;
    }
}
