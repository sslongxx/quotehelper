package com.quotehelper.app;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置预设。
 *
 * 识别：智谱 / 千问 / 自定义，都是 OpenAI 兼容的 /chat/completions。
 * 语音：智谱 / 自定义，都是 OpenAI 兼容的 /audio/speech。
 *
 * 「自定义」的字段一律留空 —— 切过去就该是空白，不能残留上一家的地址和模型。
 */
public final class Providers {

    public static final class Preset {
        public final String id;
        public final String label;
        public final String endpoint;
        public final String model;
        /** 只有语音预设用得到，识别预设为空串 */
        public final String voice;

        Preset(String id, String label, String endpoint, String model, String voice) {
            this.id = id;
            this.label = label;
            this.endpoint = endpoint;
            this.model = model;
            this.voice = voice;
        }
    }

    private static final List<Preset> VISION = new ArrayList<>();
    private static final List<Preset> SPEECH = new ArrayList<>();

    static {
        VISION.add(new Preset("zhipu", "智谱",
                "https://open.bigmodel.cn/api/paas/v4/chat/completions",
                "glm-5.3v", ""));
        VISION.add(new Preset("qwen", "千问",
                "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
                "qwen3-vl-flash", ""));
        VISION.add(new Preset("custom", "自定义", "", "", ""));

        SPEECH.add(new Preset("zhipu-tts", "智谱",
                "https://open.bigmodel.cn/api/paas/v4/audio/speech",
                "glm-tts", "tongtong"));
        SPEECH.add(new Preset("custom-tts", "自定义", "", "", ""));
    }

    private Providers() {}

    public static List<Preset> all() {
        return VISION;
    }

    public static List<Preset> speech() {
        return SPEECH;
    }

    public static Preset get(String id) {
        for (Preset p : VISION) {
            if (p.id.equals(id)) return p;
        }
        return VISION.get(0);
    }

    public static Preset getSpeech(String id) {
        for (Preset p : SPEECH) {
            if (p.id.equals(id)) return p;
        }
        return SPEECH.get(0);
    }
}
