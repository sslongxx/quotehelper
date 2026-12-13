package com.quotehelper.app;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;

public class XlsxBuilderTest {

    @Test
    public void buildsXlsxFile() throws Exception {
        List<QuoteItem> items = new ArrayList<>();
        items.add(new QuoteItem("A", 100, 2));
        items.add(new QuoteItem("B", 50, 4));
        items.add(new QuoteItem("C", 500, 1));

        byte[] bytes = XlsxBuilder.build(items, "品名");
        assertTrue(bytes.length > 1000);

        File out = new File("build/tmp/test.xlsx");
        File parent = out.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        Files.write(out.toPath(), bytes);
    }
}
