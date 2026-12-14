package com.quotehelper.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * 设置页。
 *
 * 识别和朗读两套配置都在这一页：开关、服务商预设、接口地址、模型、Key。
 * 原先这四百多行和业务逻辑混在 MainActivity 里，现在它只管「这一页长什么样、点了存哪里」。
 *
 * 控件留着引用不急着丢：按返回键离开时 {@link #save()} 照样能把眼前填的东西存下来，
 * 用户不会因为忘了点「保存」而白填一遍。
 */
public class SettingsPage {

    /** 这一页需要别人帮忙的几件事 */
    public interface Host {
        void toast(String s);

        boolean isGone();

        /** 试听一句：朗读那套逻辑不归这一页管 */
        void previewTts();

        /** 点完「保存」之后回首页 */
        void onSaved();
    }

    private static final int INK = Ui.INK;
    private static final int GREY = Ui.GREY;
    private static final int PRIMARY = Ui.PRIMARY;
    private static final int LINE = Ui.LINE;
    private static final int WARN = Ui.WARN;

    private final Activity act;
    private final Ui ui;
    private final Prefs prefs;
    private final CloudTts cloud;
    private final ExecutorService pool;
    private final Host host;

    private Tts tts;

    /* ---------- 朗读配置 ---------- */
    private TextView ttsStatusView;
    private TextView ttsDetailView;
    private LinearLayout ttsLocalBox;
    private LinearLayout ttsCloudBox;
    private TextView[] ttsModeChips;
    private EditText ttsEndpointField;
    private EditText ttsModelField;
    private EditText ttsVoiceField;
    private EditText ttsKeyField;
    private String ttsModeSel = "local";
    private String ttsProviderSel = "zhipu-tts";
    private boolean ttsUiLocal = true;

    /* ---------- 识别配置 ---------- */
    private Switch cfgOnline;
    private EditText cfgEndpoint;
    private EditText cfgModel;
    private EditText cfgKey;
    private String cfgProvider = "zhipu";

    public SettingsPage(Activity act, Ui ui, Prefs prefs, Tts tts, CloudTts cloud,
                        ExecutorService pool, Host host) {
        this.act = act;
        this.ui = ui;
        this.prefs = prefs;
        this.tts = tts;
        this.cloud = cloud;
        this.pool = pool;
        this.host = host;
    }

    /** 语音引擎被重建后，把新的那个交给这一页 */
    public void setTts(Tts t) {
        this.tts = t;
        onTtsChanged();
    }

    /** 语音引擎就绪或失败时调用，刷新状态那一行 */
    public void onTtsChanged() {
        refreshTtsStatus();
        if (ttsDetailView != null && tts != null) ttsDetailView.setText(tts.detail());
    }

    /* ==================== 页面 ==================== */

    /** 返回这一页的内容（不含左上角返回键） */
    public View build() {
        ScrollView sc = new ScrollView(act);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(ui.dp(22), 0, ui.dp(22), ui.dp(26));
        sc.addView(col);

        col.addView(ui.title("设置", 30));

        Switch online = new Switch(act);
        online.setText("有网时用 AI 识别");
        online.setTextSize(20);
        online.setChecked(prefs.onlineEnabled());
        online.setPadding(0, ui.dp(20), 0, ui.dp(10));
        col.addView(online);

        buildTtsSection(col);

        col.addView(ui.label("AI 服务商"));

        final List<Providers.Preset> presets = Providers.all();
        cfgOnline = online;
        cfgProvider = prefs.provider();

        final TextView[] chips = new TextView[presets.size()];
        LinearLayout chipGrid = new LinearLayout(act);
        chipGrid.setOrientation(LinearLayout.VERTICAL);
        chipGrid.setPadding(0, ui.dp(8), 0, ui.dp(2));

        final EditText endpoint = ui.field(prefs.endpoint(), InputType.TYPE_TEXT_VARIATION_URI);
        final EditText model = ui.field(prefs.model(), InputType.TYPE_CLASS_TEXT);
        final EditText key = ui.field(prefs.apiKey(), InputType.TYPE_TEXT_VARIATION_PASSWORD);
        cfgEndpoint = endpoint;
        cfgModel = model;
        cfgKey = key;

        for (int i = 0; i < presets.size(); i++) {
            final Providers.Preset p = presets.get(i);

            TextView chip = ui.tv(p.label, 14, INK, true);
            chip.setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(8));
            chip.setSingleLine(true);
            chip.setOnClickListener(v -> {
                cfgProvider = p.id;
                if (p.id.startsWith("custom")) {
                    // 自定义就该是空白的，不能残留上一家的地址和模型
                    endpoint.setText("");
                    model.setText("");
                } else {
                    endpoint.setText(p.endpoint);
                    model.setText(p.model);
                }
                paintChips(chips, presets, cfgProvider);
            });

            LinearLayout line;
            if (i % 2 == 0) {
                line = new LinearLayout(act);
                line.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(50));
                if (i > 0) lineLp.topMargin = ui.dp(8);
                chipGrid.addView(line, lineLp);
            } else {
                line = (LinearLayout) chipGrid.getChildAt(chipGrid.getChildCount() - 1);
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % 2 == 1) lp.leftMargin = ui.dp(8);
            chip.setLayoutParams(lp);
            chips[i] = chip;
            line.addView(chip);
        }
        col.addView(chipGrid);
        paintChips(chips, presets, cfgProvider);

        col.addView(ui.label("接口地址"));
        col.addView(endpoint);

        col.addView(ui.label("模型名称"));
        col.addView(model);

        col.addView(ui.label("API Key"));
        col.addView(key);

        TextView note = ui.tv("Key 只存在这台手机里。没网、没填 Key 或 AI 失败时，自动用手机本地识别。",
                15, GREY, false);
        note.setGravity(Gravity.LEFT);
        note.setPadding(0, ui.dp(14), 0, 0);
        col.addView(note);

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);

        TextView test = ui.action("测试 AI", 20, PRIMARY, 0, PRIMARY);
        test.setOnClickListener(v -> {
            if (!save()) {
                host.toast("先填 API Key");
                return;
            }
            runAiTest();
        });

        TextView save = ui.action("保存", 21, Color.WHITE, PRIMARY, 0);
        save.setOnClickListener(v -> {
            save();
            host.toast("已保存");
            host.onSaved();
        });

        bar.addView(test, new LinearLayout.LayoutParams(0, ui.dp(66), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, ui.dp(66), 1.1f);
        saveLp.leftMargin = ui.dp(10);
        bar.addView(save, saveLp);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = ui.dp(26);
        col.addView(bar, barLp);

        return sc;
    }

    /** 朗读区块：手机自带 / 云端语音，两套配置互不干扰 */
    private void buildTtsSection(LinearLayout col) {
        col.addView(ui.label("朗读方式"));

        ttsModeSel = prefs.ttsMode();
        ttsProviderSel = prefs.ttsProvider();
        ttsUiLocal = !"cloud".equals(ttsModeSel);

        final String[] modeIds = {"local", "cloud"};
        final String[] modeNames = {"手机自带", "云端语音"};

        ttsModeChips = new TextView[2];
        LinearLayout modeRow = new LinearLayout(act);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 2; i++) {
            final String id = modeIds[i];
            TextView chip = ui.tv(modeNames[i], 17, INK, true);
            chip.setGravity(Gravity.CENTER);
            chip.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            chip.setOnClickListener(v -> {
                ttsModeSel = id;
                ttsUiLocal = "local".equals(id);
                paintToggles(ttsModeChips, ttsUiLocal ? 0 : 1);
                ttsLocalBox.setVisibility(ttsUiLocal ? View.VISIBLE : View.GONE);
                ttsCloudBox.setVisibility(ttsUiLocal ? View.GONE : View.VISIBLE);
                prefs.setTtsMode(ttsModeSel);   // 切换即生效，不用等保存
                refreshTtsStatus();
            });
            ttsModeChips[i] = chip;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) chip.getLayoutParams();
            if (i > 0) lp.leftMargin = ui.dp(10);
            modeRow.addView(chip);
        }
        LinearLayout.LayoutParams modeRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(54));
        modeRowLp.topMargin = ui.dp(8);
        col.addView(modeRow, modeRowLp);
        paintToggles(ttsModeChips, ttsUiLocal ? 0 : 1);

        ttsStatusView = ui.tv("", 16, GREY, false);
        ttsStatusView.setPadding(0, ui.dp(12), 0, ui.dp(6));
        col.addView(ttsStatusView);

        /* ---------- 手机自带 ---------- */
        ttsLocalBox = new LinearLayout(act);
        ttsLocalBox.setOrientation(LinearLayout.VERTICAL);
        ttsLocalBox.setVisibility(ttsUiLocal ? View.VISIBLE : View.GONE);

        ttsDetailView = ui.tv(tts == null ? "" : tts.detail(), 12, GREY, false);
        ttsDetailView.setPadding(0, 0, 0, ui.dp(8));
        ttsLocalBox.addView(ttsDetailView);

        LinearLayout localBar = new LinearLayout(act);
        localBar.setOrientation(LinearLayout.HORIZONTAL);

        TextView sysSet = ui.action("语音设置", 18, PRIMARY, 0, PRIMARY);
        sysSet.setOnClickListener(v -> {
            if (!Tts.openSettings(act)) host.toast("打不开系统语音设置");
        });
        localBar.addView(sysSet, new LinearLayout.LayoutParams(0, ui.dp(54), 1f));

        if (tts != null && tts.isFailed()) {
            TextView data = ui.action("下载语音包", 18, WARN, 0, WARN);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, ui.dp(54), 1f);
            dLp.leftMargin = ui.dp(10);
            data.setOnClickListener(v -> {
                if (!Tts.openInstallData(act)) host.toast("打不开下载页");
            });
            localBar.addView(data, dLp);
        }
        ttsLocalBox.addView(localBar);

        TextView localNote = ui.tv("不联网、不花钱。听不到声音时，先按音量键把媒体音量调大。", 14, GREY, false);
        localNote.setPadding(0, ui.dp(8), 0, 0);
        ttsLocalBox.addView(localNote);
        col.addView(ttsLocalBox);

        /* ---------- 云端语音 ---------- */
        ttsCloudBox = new LinearLayout(act);
        ttsCloudBox.setOrientation(LinearLayout.VERTICAL);
        ttsCloudBox.setVisibility(ttsUiLocal ? View.GONE : View.VISIBLE);

        ttsEndpointField = ui.field(prefs.ttsEndpoint(), InputType.TYPE_TEXT_VARIATION_URI);
        ttsModelField = ui.field(prefs.ttsModel(), InputType.TYPE_CLASS_TEXT);
        ttsVoiceField = ui.field(prefs.ttsVoice(), InputType.TYPE_CLASS_TEXT);
        ttsKeyField = ui.field(prefs.ttsKeyRaw(), InputType.TYPE_TEXT_VARIATION_PASSWORD);

        ttsCloudBox.addView(ui.label("语音服务商"));
        final List<Providers.Preset> speech = Providers.speech();
        final TextView[] spChips = new TextView[speech.size()];
        LinearLayout spRow = new LinearLayout(act);
        spRow.setOrientation(LinearLayout.HORIZONTAL);
        spRow.setPadding(0, ui.dp(8), 0, ui.dp(2));

        for (int i = 0; i < speech.size(); i++) {
            final Providers.Preset p = speech.get(i);
            TextView chip = ui.tv(p.label, 15, INK, true);
            chip.setGravity(Gravity.CENTER);
            chip.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            chip.setOnClickListener(v -> {
                ttsProviderSel = p.id;
                if (p.id.startsWith("custom")) {
                    ttsEndpointField.setText("");
                    ttsModelField.setText("");
                    ttsVoiceField.setText("");
                } else {
                    ttsEndpointField.setText(p.endpoint);
                    ttsModelField.setText(p.model);
                    ttsVoiceField.setText(p.voice);
                }
                paintChips(spChips, speech, ttsProviderSel);
                refreshTtsStatus();
            });
            spChips[i] = chip;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) chip.getLayoutParams();
            if (i > 0) lp.leftMargin = ui.dp(10);
            spRow.addView(chip);
        }
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(50));
        ttsCloudBox.addView(spRow, spLp);
        paintChips(spChips, speech, ttsProviderSel);

        ttsCloudBox.addView(ui.label("接口地址"));
        ttsCloudBox.addView(ttsEndpointField);
        ttsCloudBox.addView(ui.label("模型"));
        ttsCloudBox.addView(ttsModelField);
        ttsCloudBox.addView(ui.label("音色"));
        ttsCloudBox.addView(ttsVoiceField);
        ttsCloudBox.addView(ui.label("语音 Key（留空则用上面识别那个）"));
        ttsCloudBox.addView(ttsKeyField);

        TextView cloudNote = ui.tv("智谱 glm-tts 音色：tongtong（女，默认）、chuichui、xiaochen、jam、kazi、douji、luodo。\n"
                + "按字符计费（约 2 元/万字符），同一句话合成过就缓存，不重复扣费。云端失败会自动改用手机朗读。",
                13, GREY, false);
        cloudNote.setPadding(0, ui.dp(10), 0, 0);
        ttsCloudBox.addView(cloudNote);
        col.addView(ttsCloudBox);

        ttsKeyField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshTtsStatus();
            }
        });

        TextView preview = ui.action("试听一句", 19, PRIMARY, 0, PRIMARY);
        preview.setOnClickListener(v -> host.previewTts());
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(58));
        pLp.topMargin = ui.dp(14);
        col.addView(preview, pLp);

        refreshTtsStatus();
    }

    /* ==================== 状态与保存 ==================== */

    private void paintToggles(TextView[] chips, int on) {
        for (int i = 0; i < chips.length; i++) {
            boolean sel = i == on;
            chips[i].setBackground(ui.round(sel ? PRIMARY : Color.WHITE, ui.dp(10),
                    sel ? 0 : LINE, ui.dp(2)));
            chips[i].setTextColor(sel ? Color.WHITE : INK);
        }
    }

    private void refreshTtsStatus() {
        if (ttsStatusView == null) return;
        if (ttsUiLocal) {
            ttsStatusView.setText(tts == null ? "正在准备朗读…" : tts.status());
            ttsStatusView.setTextColor(tts != null && tts.isFailed() ? WARN : GREY);
            return;
        }
        String m = ttsModelField == null ? "" : ttsModelField.getText().toString().trim();
        String v = ttsVoiceField == null ? "" : ttsVoiceField.getText().toString().trim();
        String k = ttsKeyField == null ? "" : ttsKeyField.getText().toString().trim();
        boolean noKey = k.isEmpty() && prefs.apiKey().isEmpty();
        if (m.isEmpty()) {
            ttsStatusView.setText("云端语音 · 还没填模型");
            ttsStatusView.setTextColor(WARN);
            return;
        }
        ttsStatusView.setText("云端语音 · " + m + (v.isEmpty() ? "" : " / " + v)
                + (noKey ? " · 还没有 Key" : ""));
        ttsStatusView.setTextColor(noKey ? WARN : GREY);
    }

    private void paintChips(TextView[] chips, List<Providers.Preset> presets, String id) {
        for (int i = 0; i < chips.length; i++) {
            boolean on = presets.get(i).id.equals(id);
            chips[i].setBackground(ui.round(on ? PRIMARY : Color.WHITE, ui.dp(10),
                    on ? 0 : LINE, ui.dp(2)));
            chips[i].setTextColor(on ? Color.WHITE : INK);
        }
    }

    /** 把眼前填的东西落盘；返回是否填了识别用的 Key */
    public boolean save() {
        if (cfgEndpoint == null || cfgKey == null || cfgOnline == null) return false;
        String k = cfgKey.getText().toString().trim();
        prefs.setProvider(cfgProvider);
        prefs.setOnlineEnabled(cfgOnline.isChecked());
        prefs.setEndpoint(cfgEndpoint.getText().toString().trim());
        prefs.setModel(cfgModel.getText().toString().trim());
        prefs.setApiKey(k);

        prefs.setTtsMode(ttsModeSel);
        prefs.setTtsProvider(ttsProviderSel);
        if (ttsEndpointField != null) prefs.setTtsEndpoint(ttsEndpointField.getText().toString());
        if (ttsModelField != null) prefs.setTtsModel(ttsModelField.getText().toString());
        if (ttsVoiceField != null) prefs.setTtsVoice(ttsVoiceField.getText().toString());
        if (ttsKeyField != null) prefs.setTtsKey(ttsKeyField.getText().toString());
        ttsUiLocal = !"cloud".equals(ttsModeSel);

        return !k.isEmpty();
    }

    /* ==================== 测试 AI ==================== */

    private void runAiTest() {
        final String endpoint = prefs.endpoint();
        final String model = prefs.model();
        final String key = prefs.apiKey();

        final Dialog wait = waiting("正在测试，请稍等");
        pool.execute(() -> {
            long t0 = System.currentTimeMillis();
            String body;
            boolean ok;
            try {
                List<QuoteItem> got = OnlineOcr.recognize(
                        endpoint, key, model, SampleImage.make(), OnlineOcr.PROMPT);
                long ms = System.currentTimeMillis() - t0;

                StringBuilder sb = new StringBuilder();
                sb.append("用时 ").append(String.format(Locale.US, "%.1f", ms / 1000.0)).append(" 秒\n");
                sb.append("识别出 ").append(got.size()).append(" 行：\n\n");
                for (int i = 0; i < got.size(); i++) {
                    QuoteItem it = got.get(i);
                    sb.append(i + 1).append(". ").append(it.name)
                            .append("　单价 ").append(Ui.fmt(it.price))
                            .append("　数量 ").append(Ui.fmt(it.qty)).append("\n");
                }
                sb.append("\n样张标准答案是 2 行：螺丝 10×2，角钢 5×4。");
                body = sb.toString();
                ok = true;
            } catch (Exception e) {
                body = e.getMessage() == null ? e.toString() : e.getMessage();
                // 400 + 1211 几乎都是模型名写错，直接把正确的填法给出来，省得来回猜
                if (body.contains("1211") || body.contains("模型不存在")) {
                    body = body + "\n\n模型名不对。智谱视觉模型请填：glm-4.6v"
                            + "（更快更便宜可用 glm-4.6v-flash）。";
                }
                ok = false;
            }

            final String text = body;
            final boolean pass = ok;
            act.runOnUiThread(() -> {
                try {
                    wait.dismiss();
                } catch (Throwable ignored) {
                }
                if (host.isGone()) return;
                showResult(pass ? "测试通过" : "测试没通过", text);
            });
        });
    }

    private Dialog waiting(String text) {
        Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(act);
        box.setPadding(ui.dp(28), ui.dp(24), ui.dp(28), ui.dp(24));
        box.setBackground(ui.round(Color.WHITE, ui.dp(16), 0, 0));
        box.addView(ui.tv(text, 20, INK, true));

        d.setContentView(box);
        d.setCancelable(false);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ui.dp(260), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return d;
    }

    private void showResult(String heading, String body) {
        Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(16));
        box.setBackground(ui.round(Color.WHITE, ui.dp(18), 0, 0));

        box.addView(ui.title(heading, 22));

        TextView text = ui.tv(body, 16, INK, false);
        text.setGravity(Gravity.LEFT);
        text.setTextIsSelectable(true);
        text.setLineSpacing(ui.dp(4), 1f);

        ScrollView sc = new ScrollView(act);
        sc.addView(text);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(300));
        scLp.topMargin = ui.dp(12);
        box.addView(sc, scLp);

        TextView close = ui.action("知道了", 19, Color.WHITE, PRIMARY, 0);
        close.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(60));
        closeLp.topMargin = ui.dp(12);
        box.addView(close, closeLp);

        d.setContentView(box);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (act.getResources().getDisplayMetrics().widthPixels * 0.9);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }
}
