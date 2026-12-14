package com.quotehelper.app;

/**
 * 一行报价数据。金额一律由 price * qty 现算，不存识别出的合计。
 *
 * 数量用 double 而不是 int：单子上常写「1.5 米」「2.5 公斤」，
 * 早先取整成 2 会让金额凭空多出三分之一，而且没有任何提示。
 */
public class QuoteItem {
    public String name;
    public double price;
    public double qty;

    public QuoteItem(String name, double price, double qty) {
        this.name = name == null ? "" : name;
        this.price = price;
        this.qty = qty;
    }

    public double amount() {
        return price * qty;
    }
}
