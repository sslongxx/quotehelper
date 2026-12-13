package com.quotehelper.app;

import android.graphics.Bitmap;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 有网时的识别通道：把照片直接交给视觉大模型，让它按 JSON 返回表格。
 * 不做“先 OCR 再正则”，手写单子这样更稳。
 */
public final class OnlineOcr {

    public static final String PROMPT =
            "你是报价单识别助手。图片是一张手写或打印的中文报价单、清单。\n"
                    + "请把每一行明细提取成 JSON，只输出 JSON，不要解释，不要 markdown 代码块。\n"
                    + "顶层必须是对象：{\"items\":[{\"name\":\"品名\",\"price\":12.5,\"qty\":2}]}\n"
                    + "不要直接返回数组，不要用 ``` 包起来。\n"
                    + "规则：\n"
                    + "1. 只要明细行，不要表头，不要“总计”“合计”那一行。\n"
                    + "2. price 是单价，qty 是数量，都填数字；不要输出金额，金额由程序计算。\n"
                    + "3. 看不清的数字填 0，不要猜。\n"
                    + "4. 中文数字（一二三、壹贰叁）转成阿拉伯数字。\n"
                    + "5. 品名照抄原文，不要翻译、不要补全、不要合并行。";

    private OnlineOcr() {}

    public static List<QuoteItem> recognize(String endpoint, String apiKey, String model,
                                            Bitmap bmp, String prompt) throws Exception {
        if (apiKey == null || apiKey.isEmpty()) throw new IOException("没有填 API Key");
        if (endpoint == null || endpoint.isEmpty()) throw new IOException("没有填接口地址");
        if (model == null || model.isEmpty()) throw new IOException("没有填模型名称");

        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, jpg);
        String b64 = Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);

        // 智谱与主流 OpenAI 兼容接口都接受 data URL
        String imageUrl = "data:image/jpeg;base64," + b64;

        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        JSONObject urlObj = new JSONObject();
        urlObj.put("url", imageUrl);
        image.put("image_url", urlObj);

        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", prompt == null || prompt.isEmpty() ? PROMPT : prompt);

        JSONArray content = new JSONArray();
        content.put(image);
        content.put(text);

        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", content);

        JSONArray messages = new JSONArray();
        messages.put(message);

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        body.put("temperature", 0.1);

        String resp;
        int code;
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(90000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            code = conn.getResponseCode();
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            resp = readAll(is);
            conn.disconnect();
        } catch (SocketTimeoutException e) {
            throw new IOException("网络超时。换 WiFi 或等一会儿再试");
        } catch (UnknownHostException e) {
            throw new IOException("连不上服务器。检查手机网络，或看接口地址有没有写错");
        }

        if (code < 200 || code >= 300) {
            throw new IOException(httpMessage(code, resp));
        }

        JSONObject root = new JSONObject(resp);
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IOException("返回里没有内容：" + trim(resp));

        JSONObject first = choices.optJSONObject(0);
        JSONObject msg = first == null ? null : first.optJSONObject("message");
        if (msg == null) throw new IOException("返回里没有 message：" + trim(resp));

        Object contentObj = msg.opt("content");
        String textOut;
        if (contentObj instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) contentObj;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject part = arr.optJSONObject(i);
                if (part != null) sb.append(part.optString("text", ""));
            }
            textOut = sb.toString();
        } else {
            textOut = msg.optString("content", "");
        }

        List<QuoteItem> items = OcrParser.parseModelJson(textOut);
        if (items.isEmpty()) {
            throw new IOException("模型没给出可用的表格数据。它说的是：\n" + trim(textOut));
        }
        return items;
    }

    private static String httpMessage(int code, String body) {
        String head;
        if (code == 401 || code == 403) {
            head = "Key 不对，或这个 Key 没有权限";
        } else if (code == 404) {
            head = "接口地址或模型名不对";
        } else if (code == 429) {
            head = "调用太频繁，或免费额度用完了";
        } else if (code >= 500) {
            head = "对方的服务器出错";
        } else {
            head = "请求出错";
        }
        return head + "（HTTP " + code + "）\n" + trim(body);
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 400 ? s.substring(0, 400) + "…" : s;
    }
}
