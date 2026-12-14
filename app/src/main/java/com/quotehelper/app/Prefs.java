package com.quotehelper.app;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {

    public static final String DEFAULT_ENDPOINT = Providers.get("zhipu").endpoint;
    public static final String DEFAULT_MODEL = Providers.get("zhipu").model;

    public static final String DEFAULT_TTS_ENDPOINT = Providers.getSpeech("zhipu-tts").endpoint;
    public static final String DEFAULT_TTS_MODEL = Providers.getSpeech("zhipu-tts").model;
    public static final String DEFAULT_TTS_VOICE = Providers.getSpeech("zhipu-tts").voice;

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    /* ---------------- 识别 ---------------- */

    public boolean onlineEnabled() {
        return sp.getBoolean("online", true);
    }

    public void setOnlineEnabled(boolean v) {
        sp.edit().putBoolean("online", v).apply();
    }

    public String provider() {
        String v = sp.getString("provider", "zhipu");
        v = v == null ? "" : v.trim();
        // 老版本存过 zhipu53 / bailian，这些 id 已经不存在了，归位到智谱
        for (Providers.Preset p : Providers.all()) {
            if (p.id.equals(v)) return v;
        }
        return "zhipu";
    }

    public void setProvider(String v) {
        sp.edit().putString("provider", v == null ? "zhipu" : v.trim()).apply();
    }

    public String endpoint() {
        return pick("endpoint", DEFAULT_ENDPOINT, false);
    }

    public void setEndpoint(String v) {
        sp.edit().putString("endpoint", v == null ? "" : v.trim()).apply();
    }

    public String model() {
        return fixModel(pick("model", DEFAULT_MODEL, false));
    }

    /**
     * 智谱从来没有 glm-5.3v 这个视觉模型（旧版本的错预设，接口会返回 1211 模型不存在）。
     * 老用户手机里存着这个值，光改预设救不回来，读到就换成官方编码。
     */
    private static String fixModel(String v) {
        if (v == null) return "";
        String s = v.trim();
        if ("glm-5.3v".equalsIgnoreCase(s) || "glm5.3v".equalsIgnoreCase(s)
                || "glm-5.3-v".equalsIgnoreCase(s)) {
            return DEFAULT_MODEL;
        }
        return s;
    }

    public void setModel(String v) {
        sp.edit().putString("model", v == null ? "" : v.trim()).apply();
    }

    public String apiKey() {
        String v = sp.getString("key", "");
        return v == null ? "" : v.trim();
    }

    public void setApiKey(String v) {
        sp.edit().putString("key", v == null ? "" : v.trim()).apply();
    }

    /* ---------------- 朗读 ---------------- */

    /** "local" = 手机自带离线朗读；"cloud" = 云端语音合成 */
    public String ttsMode() {
        String v = sp.getString("ttsMode", "local");
        return v == null || v.trim().isEmpty() ? "local" : v.trim();
    }

    public void setTtsMode(String v) {
        sp.edit().putString("ttsMode", v == null ? "local" : v.trim()).apply();
    }

    public boolean ttsCloud() {
        return "cloud".equals(ttsMode());
    }

    public String ttsProvider() {
        String v = sp.getString("ttsProvider", "zhipu-tts");
        v = v == null ? "" : v.trim();
        for (Providers.Preset p : Providers.speech()) {
            if (p.id.equals(v)) return v;
        }
        return "zhipu-tts";
    }

    public void setTtsProvider(String v) {
        sp.edit().putString("ttsProvider", v == null ? "zhipu-tts" : v.trim()).apply();
    }

    public String ttsEndpoint() {
        return pick("ttsEndpoint", DEFAULT_TTS_ENDPOINT, true);
    }

    public void setTtsEndpoint(String v) {
        sp.edit().putString("ttsEndpoint", v == null ? "" : v.trim()).apply();
    }

    public String ttsModel() {
        return pick("ttsModel", DEFAULT_TTS_MODEL, true);
    }

    public void setTtsModel(String v) {
        sp.edit().putString("ttsModel", v == null ? "" : v.trim()).apply();
    }

    public String ttsVoice() {
        return pick("ttsVoice", DEFAULT_TTS_VOICE, true);
    }

    public void setTtsVoice(String v) {
        sp.edit().putString("ttsVoice", v == null ? "" : v.trim()).apply();
    }

    /** 语音专用 Key；留空就复用识别那边的 Key（同一家的话不用填两遍） */
    public String ttsKey() {
        String v = ttsKeyRaw();
        return v.isEmpty() ? apiKey() : v;
    }

    /** 界面上显示用的原始值，不回落，避免把识别的 Key 填进语音输入框 */
    public String ttsKeyRaw() {
        String v = sp.getString("ttsKey", "");
        return v == null ? "" : v.trim();
    }

    public void setTtsKey(String v) {
        sp.edit().putString("ttsKey", v == null ? "" : v.trim()).apply();
    }

    /* ---------------- 内部 ---------------- */

    /**
     * 选了「自定义」就不再回落到内置默认值 —— 否则切到自定义、字段明明是空的，
     * 保存后却偷偷变回智谱的地址，用户会以为没生效。
     */
    private String pick(String key, String fallback, boolean tts) {
        String v = sp.getString(key, "");
        v = v == null ? "" : v.trim();
        if (!v.isEmpty()) return v;
        String p = tts ? ttsProvider() : provider();
        return p.startsWith("custom") ? "" : fallback;
    }
}
