package com.quotehelper.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

/** 预设与云端语音请求体的形状，改坏了会直接在这里报出来 */
public class ProvidersTest {

    @Test
    public void visionPresetsAreExactlyThree() {
        List<Providers.Preset> all = Providers.all();
        assertEquals(3, all.size());
        assertEquals("zhipu", all.get(0).id);
        assertEquals("智谱", all.get(0).label);
        assertEquals("qwen", all.get(1).id);
        assertEquals("自定义", all.get(2).label);
        assertEquals("custom", all.get(2).id);
    }

    @Test
    public void zhipuVisionPresetUsesRealModelCode() {
        // glm-5.3v 是曾经写错的值，智谱返回 400 / 1211 模型不存在
        assertEquals("glm-4.6v", Providers.get("zhipu").model);
        assertEquals("https://open.bigmodel.cn/api/paas/v4/chat/completions",
                Providers.get("zhipu").endpoint);
    }

    @Test
    public void customPresetIsBlankSoSwitchingClearsFields() {
        Providers.Preset c = Providers.get("custom");
        assertTrue(c.endpoint.isEmpty());
        assertTrue(c.model.isEmpty());
    }

    @Test
    public void speechPresetsPointAtZhipuGlmTts() {
        List<Providers.Preset> sp = Providers.speech();
        assertEquals(2, sp.size());
        assertEquals("zhipu-tts", sp.get(0).id);
        assertEquals("https://open.bigmodel.cn/api/paas/v4/audio/speech", sp.get(0).endpoint);
        assertEquals("glm-tts", sp.get(0).model);
        assertEquals("tongtong", sp.get(0).voice);
        assertTrue(sp.get(1).endpoint.isEmpty());
    }

    @Test
    public void ttsPayloadMatchesZhipuShape() throws Exception {
        JSONObject b = CloudTts.payload("glm-tts", "tongtong", "第一行，螺丝，单价10元");
        assertEquals("glm-tts", b.getString("model"));
        assertEquals("第一行，螺丝，单价10元", b.getString("input"));
        assertEquals("tongtong", b.getString("voice"));
        assertEquals("wav", b.getString("response_format"));
        assertEquals(1.0, b.getDouble("speed"), 0.0001);
    }

    @Test
    public void ttsPayloadOmitsVoiceWhenBlank() throws Exception {
        JSONObject b = CloudTts.payload("my-tts", "  ", "你好");
        assertFalse(b.has("voice"));
        assertEquals("my-tts", b.getString("model"));
    }
}
