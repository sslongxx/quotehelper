package com.quotehelper.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 系统朗读（离线 TTS）封装。
 *
 * 真机上让朗读“完全不出声”的四个原因，这里逐个兜住：
 * 1. Android 11+ 清单没声明 queries → 应用看不到语音引擎，绑定直接失败（红米这台就是这个）；
 * 2. 默认引擎不支持中文 / 缺中文语音包 → 换下一个引擎、换语言、换 voice 再试；
 * 3. 引擎迟迟不回调（部分定制系统）→ 超时后继续换，而不是一直等；
 * 4. 媒体音量为 0 → 状态里直接写出来，让人知道不是软件坏了。
 */
public class Tts {

    public interface Listener {
        void onReady();

        void onFailed(String reason);

        void onRowStart(int index);

        /** 某一句读完了，带 utteranceId，方便判断是不是最后一句 */
        void onUtterDone(String id);

        /**
         * 某一句没读出来（引擎报错）。
         * 不接这个回调的话，界面会一直停在「暂停」上，用户点了也没反应。
         */
        void onUtterError(String id);
    }

    private static final int WATCHDOG_MS = 4500;

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** 尝试过的引擎包名；null 表示“系统默认引擎” */
    private final List<String> tries = new ArrayList<>();
    private int tryIndex;
    private String currentPkg;

    private TextToSpeech engine;
    /** 每次重新尝试就加一，用来丢弃上一轮的迟到回调 */
    private int token;

    private boolean ready;
    private boolean failed;
    private String reason = "";
    private String engineName = "";

    /** 还没就绪时点朗读，先把句子存下来，就绪后一次播完 */
    private final List<String[]> pending = new ArrayList<>();

    /** 最后一次报过错的句子，用来去重 */
    private String lastErrorId = "";

    private Runnable watchdog;

    public Tts(Context ctx, Listener listener) {
        // 用 Activity 上下文：个别定制 ROM 对 application context 绑定语音服务不友好
        this.ctx = ctx;
        this.listener = listener;
        tries.add(null);   // 先试系统默认
        start();
    }

    /* ---------------- 初始化 ---------------- */

    private void start() {
        if (tryIndex >= tries.size()) {
            fail(reason.isEmpty() ? "这台手机没有能用的中文朗读" : reason);
            return;
        }
        final int my = ++token;
        final String pkg = tries.get(tryIndex++);
        currentPkg = pkg;
        ready = false;
        release();

        armWatchdog(my);
        try {
            engine = (pkg == null)
                    ? new TextToSpeech(ctx, status -> onInit(my, status))
                    : new TextToSpeech(ctx, status -> onInit(my, status), pkg);
        } catch (Throwable t) {
            reason = "语音引擎启动失败";
            next();
        }
    }

    private void onInit(int my, int status) {
        if (my != token) return;
        main.post(() -> {
            if (my != token) return;
            disarmWatchdog();
            if (status != TextToSpeech.SUCCESS || !configure()) {
                next();
                return;
            }
            ready = true;
            failed = false;
            engineName = label(currentPkg);
            attach();
            flushPending();
            listener.onReady();
        });
    }

    /** 换下一个引擎；第一次失败时把系统里能看到的其它引擎都排进来 */
    private void next() {
        release();
        if (tryIndex == 1) tries.addAll(otherEngines());
        if (tryIndex >= tries.size()) {
            fail(reason.isEmpty() ? "这台手机没有能用的中文朗读" : reason);
            return;
        }
        start();
    }

    private List<String> otherEngines() {
        List<String> out = new ArrayList<>();
        try {
            Intent i = new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            List<ResolveInfo> ris = ctx.getPackageManager().queryIntentServices(i, 0);
            for (ResolveInfo ri : ris) {
                String p = ri.serviceInfo == null ? null : ri.serviceInfo.packageName;
                if (p != null && !out.contains(p)) out.add(p);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /* ---------------- 语言 / 音色 ---------------- */

    private boolean configure() {
        if (engine == null) return false;

        try {
            engine.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
        } catch (Throwable ignored) {
        }

        if (setLang(Locale.SIMPLIFIED_CHINESE)) return preferLocalVoice();
        if (setLang(Locale.CHINA)) return preferLocalVoice();
        if (setLang(Locale.CHINESE)) return preferLocalVoice();

        Voice v = firstChineseVoice();
        if (v != null) {
            try {
                if (engine.setVoice(v) == TextToSpeech.SUCCESS) return true;
            } catch (Throwable ignored) {
            }
        }
        if (reason.isEmpty()) reason = "这个语音引擎不支持中文";
        return false;
    }

    private boolean setLang(Locale l) {
        try {
            int r = engine.setLanguage(l);
            if (r == TextToSpeech.LANG_MISSING_DATA) {
                reason = "缺中文语音包";
                return false;
            }
            if (r == TextToSpeech.LANG_NOT_SUPPORTED) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 有本地音色就用本地的，避免引擎默认挑了要联网的音色导致无声 */
    private boolean preferLocalVoice() {
        try {
            Set<Voice> vs = engine.getVoices();
            if (vs == null) return true;
            for (Voice v : vs) {
                if (v.getLocale() == null) continue;
                if (!"zh".equals(v.getLocale().getLanguage())) continue;
                if (v.isNetworkConnectionRequired()) continue;
                try {
                    engine.setVoice(v);
                } catch (Throwable ignored) {
                }
                return true;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private Voice firstChineseVoice() {
        try {
            Set<Voice> vs = engine.getVoices();
            if (vs == null) return null;
            for (Voice v : vs) {
                if (v.getLocale() != null && "zh".equals(v.getLocale().getLanguage())) return v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /* ---------------- 朗读 ---------------- */

    private void attach() {
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                int i = rowIndex(id);
                if (i >= 0) main.post(() -> listener.onRowStart(i));
            }

            @Override
            public void onDone(String id) {
                main.post(() -> listener.onUtterDone(id));
            }

            @Override
            public void onError(String id) {
                reportError(id);
            }

            @Override
            public void onError(String id, int errorCode) {
                reportError(id);
            }
        });
    }

    /** 同一句只报一次：两个 onError 重载在部分 ROM 上会先后各调一遍 */
    private void reportError(String id) {
        final String key = id == null ? "" : id;
        main.post(() -> {
            if (key.equals(lastErrorId)) return;
            lastErrorId = key;
            listener.onUtterError(id);
        });
    }

    private static int rowIndex(String id) {
        if (id == null || !id.startsWith("row")) return -1;
        try {
            return Integer.parseInt(id.substring(3));
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * 读一句话。没就绪时先排队（引擎正在准备），已确定失败则回调 onFailed。
     *
     * @param flush true = 打断当前正在读的内容
     */
    public void say(String text, String id, boolean flush) {
        if (text == null || text.isEmpty()) return;
        if (ready) {
            speakNow(text, id, flush);
            return;
        }
        if (failed) {
            listener.onFailed(reason);
            return;
        }
        if (flush) pending.clear();
        pending.add(new String[]{text, id, flush ? "1" : "0"});
    }

    private void speakNow(String text, String id, boolean flush) {
        try {
            Bundle p = new Bundle();
            p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
            engine.speak(text, flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, p, id);
        } catch (Throwable t) {
            failed = true;
            ready = false;
            reason = "朗读调用失败";
            listener.onFailed(reason);
        }
    }

    private void flushPending() {
        if (pending.isEmpty()) return;
        boolean first = true;
        for (String[] p : pending) {
            speakNow(p[0], p[1], first);
            first = false;
        }
        pending.clear();
    }

    public void stop() {
        pending.clear();
        lastErrorId = "";
        if (engine != null) {
            try {
                engine.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    public void shutdown() {
        token++;
        disarmWatchdog();
        pending.clear();
        release();
    }

    private void release() {
        if (engine != null) {
            try {
                engine.stop();
                engine.shutdown();
            } catch (Throwable ignored) {
            }
            engine = null;
        }
    }

    private void fail(String why) {
        token++;
        disarmWatchdog();
        release();
        ready = false;
        failed = true;
        reason = why;
        pending.clear();
        listener.onFailed(why);
    }

    /* ---------------- 状态 ---------------- */

    public boolean isReady() {
        return ready;
    }

    public boolean isFailed() {
        return failed;
    }

    public String status() {
        if (ready) {
            if (mediaMuted()) return "能朗读，但媒体音量是 0 —— 请按音量键调大";
            return "朗读正常" + (engineName.isEmpty() ? "" : " · " + engineName);
        }
        if (failed) return "不能朗读：" + reason;
        return "正在准备朗读…";
    }

    /** 给排查用的一行细节，正常时不显示在界面上 */
    public String detail() {
        StringBuilder sb = new StringBuilder();
        sb.append("引擎 ").append(engineName.isEmpty() ? "未确定" : engineName);
        if (currentPkg != null) sb.append("（").append(currentPkg).append("）");
        sb.append("，已试 ").append(Math.min(tryIndex, tries.size())).append(" 个");
        if (failed && !reason.isEmpty()) sb.append("，原因：").append(reason);
        return sb.toString();
    }

    public boolean mediaMuted() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private String label(String pkg) {
        String p = pkg;
        if (p == null) {
            try {
                p = Settings.Secure.getString(ctx.getContentResolver(), "tts_default_synth");
            } catch (Throwable ignored) {
            }
        }
        if (p == null || p.isEmpty()) return "";
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(p, 0);
            CharSequence c = pm.getApplicationLabel(ai);
            return c == null ? "" : c.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- 跳系统设置 ---------------- */

    public static boolean openSettings(Context c) {
        // 系统没有公开常量，各家用的是这个字符串；打不开再退到辅助功能设置
        Intent i = new Intent("com.android.settings.TTS_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
            return true;
        } catch (Throwable ignored) {
        }
        try {
            c.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean openInstallData(Context c) {
        try {
            c.startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable t) {
            return openSettings(c);
        }
    }

    /* ---------------- 超时 ---------------- */

    private void armWatchdog(int my) {
        disarmWatchdog();
        watchdog = () -> {
            if (my != token) return;
            if (reason.isEmpty()) reason = "语音引擎没有响应";
            next();
        };
        main.postDelayed(watchdog, WATCHDOG_MS);
    }

    private void disarmWatchdog() {
        if (watchdog != null) {
            main.removeCallbacks(watchdog);
            watchdog = null;
        }
    }
}
