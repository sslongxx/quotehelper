package com.quotehelper.app;

/** 一行报价数据。金额一律由 price * qty 现算，不存识别出的合计。 */
public class QuoteItem {
    public String name;
    public double price;
    public int qty;

    public QuoteItem(String name, double price, int qty) {
        this.name = name == null ? "" : name;
        this.price = price;
        this.qty = qty;
    }

    public double amount() {
        return price * qty;
    }
}
