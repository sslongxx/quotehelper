package com.quotehelper.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 云端语音合成（OpenAI 兼容的 /audio/speech）。
 *
 * 智谱 GLM-TTS 就是这个形状：
 *   POST https://open.bigmodel.cn/api/paas/v4/audio/speech
 *   {"model":"glm-tts","input":"...","voice":"tongtong","response_format":"wav"}
 *   → 直接返回音频字节
 *
 * 所以任何兼容这个接口的服务，只要换地址 / 模型 / 音色就能用。
 * 合成结果按「模型+音色+文字」缓存，同一句话不重复花钱。
 */
public class CloudTts {

    public interface Done {
        void onDone();
    }

    public interface Fail {
        void onFail(String msg);
    }

    private static final int MAX_CACHE = 24;
    private static final int MAX_CHARS = 900;   // 智谱上限 1024，留点余量

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Map<String, File> cache = new LinkedHashMap<String, File>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, File> eldest) {
            if (size() > MAX_CACHE) {
                eldest.getValue().delete();
                return true;
            }
            return false;
        }
    };

    private MediaPlayer player;
    /** 每次说话/停止就加一，丢弃过期的异步结果 */
    private int token;

    public CloudTts(Context c) {
        ctx = c.getApplicationContext();
    }

    public void stop() {
        token++;
        main.post(this::releasePlayer);
    }

    public void speak(final String endpoint, final String key, final String model, final String voice,
                      String text, final Done done, final Fail fail) {
        if (text == null || text.trim().isEmpty()) {
            done.onDone();
            return;
        }
        String clean = text.trim();
        if (clean.length() > MAX_CHARS) clean = clean.substring(0, MAX_CHARS);

        final int my = ++token;
        final String cacheKey = model + "|" + voice + "|" + clean;

        // 先看磁盘。内存 map 重启就空了，只认它的话同一句话每次打开 App 都要重新花钱合成。
        File disk = cacheFile(cacheKey);
        if (disk.exists() && disk.length() > 800) {
            cache.put(cacheKey, disk);
            play(disk, my, done, fail);
            return;
        }

        final String finalText = clean;
        pool.execute(() -> {
            try {
                File f = synth(endpoint, key, model, voice, finalText);
                main.post(() -> {
                    if (my != token) return;
                    cache.put(cacheKey, f);
                    play(f, my, done, fail);
                });
            } catch (final Exception e) {
                main.post(() -> {
                    if (my != token) return;
                    fail.onFail(msg(e));
                });
            }
        });
    }

    /* ---------------- 合成 ---------------- */

    /** 供单元测试检查请求体形状 */
    public static JSONObject payload(String model, String voice, String text) throws Exception {
        JSONObject b = new JSONObject();
        b.put("model", model);
        b.put("input", text);
        if (voice != null && !voice.trim().isEmpty()) b.put("voice", voice.trim());
        b.put("response_format", "wav");
        b.put("speed", 1.0);
        return b;
    }

    private File synth(String endpoint, String key, String model, String voice, String text) throws Exception {
        if (endpoint == null || endpoint.trim().isEmpty()) throw new Exception("语音接口地址没填");
        if (key == null || key.trim().isEmpty()) throw new Exception("语音 Key 没填");

        byte[] body = payload(model, voice, text).toString().getBytes("UTF-8");

        HttpURLConnection c = (HttpURLConnection) new URL(endpoint.trim()).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Authorization", "Bearer " + key.trim());
        c.setFixedLengthStreamingMode(body.length);
        try (OutputStream os = c.getOutputStream()) {
            os.write(body);
        }

        int code = c.getResponseCode();
        if (code != 200) {
            String errBody = read(c.getErrorStream());
            c.disconnect();
            String server = serverMessage(errBody);
            String extra = !server.isEmpty() ? "\n" + server
                    : (errBody.trim().isEmpty() ? "" : "\n" + shortText(errBody));
            throw new Exception(hint(code) + "（HTTP " + code + "）" + extra);
        }

        String type = c.getContentType();
        if (type != null && type.toLowerCase().contains("json")) {
            // 200 也可能是 {"error":...}，别把 JSON 当音频播
            String s = shortText(read(c.getInputStream()));
            c.disconnect();
            throw new Exception("接口返回的是文字不是音频：\n" + s);
        }

        File out = cacheFile(model + "|" + voice + "|" + text);
        try (InputStream in = c.getInputStream();
             OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } finally {
            c.disconnect();
        }

        if (!out.exists() || out.length() < 800) {
            out.delete();
            throw new Exception("合成出来的音频是空的");
        }
        return out;
    }

    /** 把 {"error":{"code":"1113","message":"账户余额不足"}} 里的原话摘出来 */
    private static String serverMessage(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JSONObject o = new JSONObject(body);
            JSONObject e = o.optJSONObject("error");
            if (e != null) {
                String m = e.optString("message", "");
                String c = e.optString("code", "");
                if (!m.isEmpty()) return c.isEmpty() ? m : m + "（错误码 " + c + "）";
            }
            String m = o.optString("message", "");
            return m;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String hint(int code) {
        if (code == 400) return "请求被拒绝，模型名或音色可能不对";
        if (code == 401 || code == 403) return "Key 不对或没有这个模型的权限";
        if (code == 404) return "地址或模型名不对";
        if (code == 429) return "限流或额度用完了";
        if (code >= 500) return "对方服务出错";
        return "合成失败";
    }

    /* ---------------- 播放 ---------------- */

    private void play(File f, int my, Done done, Fail fail) {
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setDataSource(f.getAbsolutePath());
            player.setOnCompletionListener(mp -> {
                if (my == token) {
                    releasePlayer();
                    done.onDone();
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (my == token) fail.onFail("音频播放失败");
                return true;
            });
            player.prepare();
            player.start();
        } catch (Throwable t) {
            releasePlayer();
            fail.onFail("音频播放失败：" + t.getMessage());
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
    }

    public void shutdown() {
        token++;
        releasePlayer();
        pool.shutdownNow();
    }

    /* ---------------- 工具 ---------------- */

    /** 合成结果落在缓存目录；文件名就是缓存键的 md5，所以重启后也能按图索骥 */
    private File cacheFile(String cacheKey) {
        return new File(ctx.getCacheDir(), "tts_" + md5(cacheKey) + ".wav");
    }

    private static String read(InputStream in) {
        if (in == null) return "";
        try (InputStream i = in; ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = i.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String shortText(String s) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }

    private static String msg(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private static String md5(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                // 必须先 & 0xff：直接格式化负的 byte 会得到 8 位十六进制，
                // 文件名长度会随机膨胀，最长能超出文件系统 255 字节的上限
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
