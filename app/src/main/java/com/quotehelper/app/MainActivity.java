package com.quotehelper.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_CAMERA = 1001;
    private static final int REQ_GALLERY = 1002;

    private static final int INK = 0xFF111111;
    private static final int GREY = 0xFF666666;
    private static final int PRIMARY = 0xFF1F63D6;
    private static final int GREEN = 0xFF15803D;
    private static final int LINE = 0xFFE5E5E5;
    private static final int BG = 0xFFFFFFFF;
    private static final int SOFT = 0xFFEAF1FF;
    private static final int WARN = 0xFFC2410C;

    private enum Screen {HOME, CAMERA, CONFIRM, TABLE, SETTINGS}

    private Screen screen = Screen.HOME;
    private LinearLayout root;

    private final List<QuoteItem> items = new ArrayList<>();
    private final List<LinearLayout> rowViews = new ArrayList<>();
    private final List<ImageView> rowSpeakers = new ArrayList<>();

    private File pendingPhoto;
    private Prefs prefs;
    private Tts tts;
    private CloudTts cloud;
    /** 朗读不可用只提醒一次，别每次点都弹 */
    private boolean ttsWarned;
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

    /** 每次开始识别就加一，用来丢掉“已经离开页面才回来的”结果 */
    private int job = 0;

    /** 这次结果是不是本机认的：本机认的要额外提醒，避免用户把错表发出去 */
    private boolean lastWasLocal = true;

    /** AI 出现 401/403/余额这类硬失败后，暂停调用半小时，避免每次都白等 */
    private long onlineSkipUntil = 0;
    private boolean authToastShown = false;

    /** 每开始一轮朗读就加一，用来丢掉上一轮的迟到回调 */
    private int speakJob = 0;

    /* 朗读状态：IDLE 没在读，PLAYING 正在读，PAUSED 暂停中 */
    private static final int IDLE = 0;
    private static final int PLAYING = 1;
    private static final int PAUSED = 2;
    private int readState = IDLE;
    private List<Utter> readList;
    /** 暂停/继续的起点：readList 的下标 */
    private int pausedPos = 0;
    private String lastUtterId;
    private TextView replayBtn;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        setContentView(root);

        cloud = new CloudTts(this);
        initTts();
        showHome();
    }

    /* ==================== 首页：只有三行字 ==================== */

    private void showHome() {
        screen = Screen.HOME;
        job++;
        stopSpeak();
        items.clear();
        root.removeAllViews();

        addHomeItem("拍照识别", 46, v -> showCamera());
        addHomeItem("相册导入识别", 38, v -> openGallery());
        addHomeItem("设置", 34, v -> showSettings());
    }

    private void addHomeItem(String text, float size, View.OnClickListener l) {
        TextView t = tv(text, size, INK, true);
        t.setBackgroundResource(selectableBg());
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(t, lp);
    }

    /* ==================== 左上角返回 ==================== */

    private LinearLayout pageHeader(Runnable onBack) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(4), dp(4), 0);

        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(INK);
        back.setContentDescription("返回");
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setPadding(dp(13), dp(13), dp(13), dp(13));
        back.setBackgroundResource(selectableBg());
        back.setOnClickListener(v -> onBack.run());

        bar.addView(back, new LinearLayout.LayoutParams(dp(56), dp(56)));
        return bar;
    }

    /* ==================== 拍照页：四个大字 + 返回 ==================== */

    private void showCamera() {
        screen = Screen.CAMERA;
        job++;
        stopSpeak();
        root.removeAllViews();

        root.addView(pageHeader(this::showHome));

        TextView t = tv("拍照识别", 56, INK, true);
        t.setBackgroundResource(selectableBg());
        t.setOnClickListener(v -> startCamera());
        root.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void showBusy(String text) {
        root.removeAllViews();
        TextView t = tv(text, 48, INK, true);
        root.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void startCamera() {
        try {
            File dir = new File(getCacheDir(), "images");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("no dir");

            pendingPhoto = new File(dir, "shot_" + System.currentTimeMillis() + ".jpg");
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", pendingPhoto);

            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_CAMERA);
        } catch (Exception e) {
            toast("没有找到相机");
        }
    }

    private void openGallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "选择单子照片"), REQ_GALLERY);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (resultCode != RESULT_OK) {
            if (screen == Screen.CAMERA) showCamera();
            return;
        }

        if (requestCode == REQ_CAMERA && pendingPhoto != null) {
            process(pendingPhoto);
        } else if (requestCode == REQ_GALLERY && data != null && data.getData() != null) {
            showBusy("正在识别");
            Uri uri = data.getData();
            pool.execute(() -> {
                try {
                    File f = BitmapUtils.copyToCache(this, uri);
                    runOnUiThread(() -> process(f));
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        showCamera();
                        toast("读不到这张图");
                    });
                }
            });
        }
    }

    /* ==================== 识别：有网 AI，无网本地 ==================== */

    private void process(File file) {
        final int my = ++job;
        showBusy("正在识别");

        pool.execute(() -> {
            Bitmap bmp = BitmapUtils.decodeFile(file, 1600);
            if (bmp == null) {
                fail(my, null, "", false, "这张图打不开，可能是文件坏了");
                return;
            }

            final boolean useOnline = prefs.onlineEnabled()
                    && hasNetwork()
                    && !prefs.apiKey().isEmpty()
                    && System.currentTimeMillis() > onlineSkipUntil;

            String onlineErr = null;
            if (useOnline) {
                try {
                    List<QuoteItem> got = OnlineOcr.recognize(
                            prefs.endpoint(), prefs.apiKey(), prefs.model(), bmp, OnlineOcr.PROMPT);
                    if (got != null && !got.isEmpty()) {
                        success(my, got, "AI 识别");
                        return;
                    }
                    onlineErr = "AI 返回了内容，但里面没有明细行";
                } catch (Exception e) {
                    onlineErr = e.getMessage();
                    if (isAuthProblem(onlineErr)) {
                        // 401/403/余额：短时间内别再白跑一遍，直接走本地
                        onlineSkipUntil = System.currentTimeMillis() + 30 * 60 * 1000L;
                        if (!authToastShown) {
                            authToastShown = true;
                            runOnUiThread(() -> toast("AI 暂时用不了（认证或额度问题），先用手机识别"));
                        }
                    }
                }
            }

            final String err = onlineErr;
            LocalOcr.recognize(bmp, new LocalOcr.Callback() {
                @Override
                public void onResult(List<QuoteItem> its, String rawText) {
                    if (its == null || its.isEmpty()) {
                        fail(my, err, rawText, useOnline, null);
                    } else {
                        success(my, its, err == null ? "本机识别" : "本机识别（AI 没成功）");
                    }
                }

                @Override
                public void onError(Exception e) {
                    fail(my, err, "", useOnline, "手机本地识别出错：" + brief(e.getMessage()));
                }
            });
        });
    }

    /** 401/403/余额不足：属于“配置或额度”问题，重试也没用 */
    private static boolean isAuthProblem(String msg) {
        if (msg == null) return false;
        return msg.contains("HTTP 401") || msg.contains("HTTP 403")
                || msg.contains("余额") || msg.contains("实名")
                || msg.contains("未开通") || msg.contains("无权");
    }

    private void success(int my, List<QuoteItem> its, String source) {
        if (my != job) return;
        runOnUiThread(() -> {
            if (my != job) return;
            items.clear();
            items.addAll(its);
            lastWasLocal = !source.startsWith("AI");
            showConfirm();
            toast(source + "，" + its.size() + " 行");
        });
    }

    /**
     * 认不出来时的收场：回到首页，并说清楚“卡在哪一步”，再给两条出路。
     * 之所以不在拍照页干等，是因为用户不知道还能做什么。
     */
    private void fail(int my, String onlineErr, String rawText, boolean triedOnline, String extra) {
        if (my != job) return;
        runOnUiThread(() -> {
            if (my != job) return;
            showHome();

            StringBuilder msg = new StringBuilder();
            if (extra != null && !extra.isEmpty()) {
                msg.append(extra);
            } else if (onlineErr != null) {
                msg.append("AI 这次没通：").append(brief(onlineErr));
                msg.append("\n\n手机本地也没认出表格。");
            } else if (triedOnline) {
                msg.append("AI 和手机本地都没认出表格。");
            } else {
                msg.append("手机本地没认出表格。");
            }

            String raw = rawText == null ? "" : rawText.trim();
            if (!raw.isEmpty()) {
                msg.append("\n\n手机认到的字：").append(clip(raw, 80));
            }

            try {
                new AlertDialog.Builder(this)
                        .setTitle("没认出来")
                        .setMessage(msg.toString())
                        .setPositiveButton("重拍一张", (d, w) -> showCamera())
                        .setNegativeButton("手动填表", (d, w) -> startManual())
                        .show();
            } catch (Throwable t) {
                toast("没认出来，请再拍一张");
            }
        });
    }

    /** 认不出来时的兜底：给一张空表，用加减号就能填出报价单 */
    private void startManual() {
        items.clear();
        items.add(new QuoteItem("", 0, 1));
        showConfirm();
        root.postDelayed(() -> openEdit(items.size() - 1), 150);
    }

    private static String clip(String s, int max) {
        String t = s.replace('\n', ' ').trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private boolean hasNetwork() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    /* ==================== 确认页 ==================== */

    private void showConfirm() {
        screen = Screen.CONFIRM;
        stopSpeak();
        root.removeAllViews();

        root.addView(pageHeader(this::showCamera));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), 0, dp(20), dp(12));
        root.addView(col, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        col.addView(title("核对一下", 26));

        TextView hint = tv("点下面的『总体朗读』听一遍，哪一行不对就点那一行", 17, GREY, false);
        hint.setGravity(Gravity.LEFT);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        hintLp.bottomMargin = dp(10);
        col.addView(hint, hintLp);

        if (lastWasLocal) {
            TextView warn = tv("这次没连上 AI，是本机认的，可能认错", 16, WARN, true);
            warn.setGravity(Gravity.LEFT);
            warn.setPadding(0, 0, 0, dp(10));
            col.addView(warn);
        }

        ScrollView sc = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sc.addView(list);
        col.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rowViews.clear();
        rowSpeakers.clear();
        for (int i = 0; i < items.size(); i++) {
            LinearLayout row = buildRow(i);
            rowViews.add(row);
            list.addView(row);
            if (i < items.size() - 1) list.addView(divider());
        }

        TextView addRow = tv("加一行", 18, GREY, false);
        addRow.setPadding(0, dp(12), 0, dp(4));
        addRow.setOnClickListener(v -> {
            items.add(new QuoteItem("", 0, 1));
            showConfirm();
            root.postDelayed(() -> openEdit(items.size() - 1), 120);
        });
        col.addView(addRow);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(12), 0, 0);

        replayBtn = action("总体朗读", 21, INK, 0, LINE);
        replayBtn.setOnClickListener(v -> onReplayClick());

        TextView ok = action("都对，做表", 22, Color.WHITE, GREEN, 0);
        ok.setOnClickListener(v -> {
            if (items.isEmpty()) {
                toast("还没有内容");
                return;
            }
            showTable();
        });

        bar.addView(replayBtn, new LinearLayout.LayoutParams(0, dp(76), 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, dp(76), 1.2f);
        okLp.leftMargin = dp(10);
        bar.addView(ok, okLp);

        col.addView(bar);
    }

    private LinearLayout buildRow(int index) {
        QuoteItem it = items.get(index);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(14), dp(4), dp(14));
        row.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView name = tv(it.name, 30, INK, true);
        name.setGravity(Gravity.LEFT);
        TextView calc = tv(fmt(it.price) + "元 × " + it.qty + " = " + fmt(it.amount()) + "元", 21, GREY, false);
        calc.setGravity(Gravity.LEFT);
        calc.setPadding(0, dp(4), 0, 0);

        left.addView(name);
        left.addView(calc);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView edit = tv("改", 18, PRIMARY, true);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.addView(edit);

        ImageView speaker = new ImageView(this);
        speaker.setImageResource(R.drawable.ic_speaker);
        speaker.setColorFilter(GREY);
        speaker.setContentDescription("朗读第 " + (index + 1) + " 行");
        speaker.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        speaker.setPadding(dp(12), dp(12), dp(12), dp(12));
        speaker.setBackgroundResource(selectableBg());
        speaker.setOnClickListener(v -> speakRow(index));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        spLp.leftMargin = dp(2);
        row.addView(speaker, spLp);
        rowSpeakers.add(speaker);

        row.setOnClickListener(v -> openEdit(index));
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    /* ==================== 改一行 ==================== */

    private void openEdit(int index) {
        if (index < 0 || index >= items.size()) return;
        stopSpeak();

        QuoteItem it = items.get(index);
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(20), dp(22), dp(20));
        box.setBackground(round(Color.WHITE, dp(20), 0, 0));

        box.addView(title("改第 " + (index + 1) + " 行", 24));

        TextView nameLabel = tv("名称", 16, GREY, false);
        nameLabel.setGravity(Gravity.LEFT);
        nameLabel.setPadding(0, dp(14), 0, dp(6));
        box.addView(nameLabel);

        EditText name = new EditText(this);
        name.setText("—".equals(it.name) ? "" : it.name);
        name.setTextSize(26);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(name);

        EditText price = numberInput(it.price);
        EditText qty = numberInput(it.qty);
        price.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        qty.setInputType(InputType.TYPE_CLASS_NUMBER);

        box.addView(stepper("单价（元）", price, true));
        box.addView(stepper("数量", qty, false));

        TextView totalView = tv("合计：" + fmt(it.amount()) + " 元", 21, INK, true);
        totalView.setGravity(Gravity.LEFT);
        totalView.setPadding(0, dp(14), 0, dp(16));
        box.addView(totalView);

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                totalView.setText("合计：" + fmt(num(price) * num(qty)) + " 元");
            }
        };
        price.addTextChangedListener(watcher);
        qty.addTextChangedListener(watcher);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);

        TextView del = action("删掉这行", 19, WARN, 0xFFFDF1EC, 0);
        del.setOnClickListener(v -> {
            items.remove(index);
            d.dismiss();
            if (items.isEmpty()) {
                showCamera();
            } else {
                showConfirm();
            }
        });

        TextView save = action("改好了", 19, Color.WHITE, PRIMARY, 0);
        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            double p = Math.max(0, num(price));
            int q = (int) Math.max(0, Math.round(num(qty)));
            items.set(index, new QuoteItem(n.isEmpty() ? "—" : n, p, q));
            d.dismiss();
            showConfirm();
            root.postDelayed(() -> speakRow(index), 300);
        });

        bar.addView(del, new LinearLayout.LayoutParams(0, dp(62), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, dp(62), 1.2f);
        saveLp.leftMargin = dp(10);
        bar.addView(save, saveLp);
        box.addView(bar);

        d.setContentView(box);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = 0.4f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
    }

    private LinearLayout stepper(String label, EditText input, boolean price) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView l = tv(label, 16, GREY, false);
        l.setGravity(Gravity.LEFT);
        l.setPadding(0, dp(14), 0, dp(6));
        box.addView(l);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView minus = stepBtn("−");
        TextView plus = stepBtn("＋");

        minus.setOnClickListener(v -> adjust(input, -1, price));
        plus.setOnClickListener(v -> adjust(input, 1, price));

        row.addView(minus, new LinearLayout.LayoutParams(dp(64), dp(64)));
        row.addView(input, new LinearLayout.LayoutParams(0, dp(64), 1f));
        row.addView(plus, new LinearLayout.LayoutParams(dp(64), dp(64)));

        box.addView(row);
        return box;
    }

    private TextView stepBtn(String s) {
        TextView t = tv(s, 32, INK, true);
        t.setBackground(round(0xFFF8F7F3, dp(14), LINE, dp(2)));
        return t;
    }

    private void adjust(EditText input, int delta, boolean price) {
        double v = num(input);
        if (price) {
            v = Math.max(0, v + delta);
            input.setText(trimNum(v));
        } else {
            int q = (int) Math.max(0, Math.round(v) + delta);
            input.setText(String.valueOf(q));
        }
        input.setSelection(input.getText().length());
    }

    private EditText numberInput(double value) {
        EditText e = new EditText(this);
        e.setText(trimNum(value));
        e.setTextSize(30);
        e.setGravity(Gravity.CENTER);
        e.setSingleLine(true);
        e.setBackground(round(0xFFF8F7F3, dp(14), LINE, dp(2)));
        return e;
    }

    private double num(EditText e) {
        try {
            String s = e.getText().toString().trim();
            if (s.isEmpty()) return 0;
            return Double.parseDouble(s);
        } catch (Exception ex) {
            return 0;
        }
    }

    /* ==================== 表格页 ==================== */

    private void showTable() {
        screen = Screen.TABLE;
        stopSpeak();
        root.removeAllViews();

        root.addView(pageHeader(this::showConfirm));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), 0, dp(20), dp(20));
        root.addView(col, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        col.addView(title("报价表", 30));

        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tableLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        tableLp.topMargin = dp(10);
        col.addView(table, tableLp);

        table.addView(tableRow("品名", "单价", "数量", "合计", true));
        table.addView(divider());

        for (int i = 0; i < items.size(); i++) {
            QuoteItem it = items.get(i);
            table.addView(tableRow(it.name, fmt(it.price) + "元", String.valueOf(it.qty),
                    fmt(it.amount()) + "元", false));
            if (i < items.size() - 1) table.addView(divider());
        }

        table.addView(divider());

        LinearLayout totalRow = new LinearLayout(this);
        totalRow.setOrientation(LinearLayout.HORIZONTAL);
        totalRow.setGravity(Gravity.CENTER_VERTICAL);
        totalRow.setPadding(0, dp(18), 0, dp(18));

        TextView totalLabel = tv("总计", 22, INK, true);
        totalLabel.setGravity(Gravity.LEFT);
        TextView totalValue = tv(fmt(total()) + " 元", 36, INK, true);
        totalValue.setGravity(Gravity.RIGHT);

        totalRow.addView(totalLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        totalRow.addView(totalValue);
        col.addView(totalRow);

        TextView share = action("发到微信", 26, Color.WHITE, PRIMARY, 0);
        share.setOnClickListener(v -> shareXlsx());
        col.addView(share, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80)));
    }

    private LinearLayout tableRow(String a, String b, String c, String d, boolean header) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(header ? 10 : 14), 0, dp(header ? 10 : 14));

        row.addView(cell(a, header ? 16 : 21, header ? GREY : INK, header || !header, 0.34f, Gravity.LEFT));
        row.addView(cell(b, header ? 16 : 20, header ? GREY : INK, header, 0.22f, Gravity.CENTER));
        row.addView(cell(c, header ? 16 : 20, header ? GREY : INK, header, 0.16f, Gravity.CENTER));
        row.addView(cell(d, header ? 16 : 20, header ? GREY : INK, header, 0.28f, Gravity.RIGHT));

        return row;
    }

    private TextView cell(String s, float size, int color, boolean bold, float weight, int gravity) {
        TextView t = tv(s, size, color, bold);
        t.setGravity(gravity);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return t;
    }

    private void shareXlsx() {
        try {
            byte[] bytes = XlsxBuilder.build(items, "品名");

            File dir = new File(getCacheDir(), "files");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("no dir");

            String name = "报价表_" + new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date()) + ".xlsx";
            File f = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(bytes);
            }

            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "发送报价表"));
        } catch (Exception e) {
            toast("生成表格失败");
        }
    }

    /* ==================== 设置 ==================== */

    private void showSettings() {
        screen = Screen.SETTINGS;
        stopSpeak();
        root.removeAllViews();

        root.addView(pageHeader(this::showHome));

        ScrollView sc = new ScrollView(this);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), 0, dp(22), dp(26));
        sc.addView(col);

        col.addView(title("设置", 30));

        Switch online = new Switch(this);
        online.setText("有网时用 AI 识别");
        online.setTextSize(20);
        online.setChecked(prefs.onlineEnabled());
        online.setPadding(0, dp(20), 0, dp(10));
        col.addView(online);

        /* ---------- 朗读 ---------- */
        buildTtsSection(col);

        col.addView(label("AI 服务商"));

        final List<Providers.Preset> presets = Providers.all();
        final String[] sel = {prefs.provider()};

        final TextView[] chips = new TextView[presets.size()];
        LinearLayout chipGrid = new LinearLayout(this);
        chipGrid.setOrientation(LinearLayout.VERTICAL);
        chipGrid.setPadding(0, dp(8), 0, dp(2));

        final EditText endpoint = field(prefs.endpoint(), InputType.TYPE_TEXT_VARIATION_URI);
        final EditText model = field(prefs.model(), InputType.TYPE_CLASS_TEXT);
        final EditText key = field(prefs.apiKey(), InputType.TYPE_TEXT_VARIATION_PASSWORD);

        for (int i = 0; i < presets.size(); i++) {
            final Providers.Preset p = presets.get(i);

            TextView chip = tv(p.label, 14, INK, true);
            chip.setPadding(dp(2), dp(8), dp(2), dp(8));
            chip.setSingleLine(true);
            chip.setOnClickListener(v -> {
                sel[0] = p.id;
                if (p.id.startsWith("custom")) {
                    // 自定义就该是空白的，不能残留上一家的地址和模型
                    endpoint.setText("");
                    model.setText("");
                } else {
                    endpoint.setText(p.endpoint);
                    model.setText(p.model);
                }
                paintChips(chips, presets, sel[0]);
            });

            LinearLayout line;
            if (i % 2 == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
                if (i > 0) lineLp.topMargin = dp(8);
                chipGrid.addView(line, lineLp);
            } else {
                line = (LinearLayout) chipGrid.getChildAt(chipGrid.getChildCount() - 1);
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % 2 == 1) lp.leftMargin = dp(8);
            chip.setLayoutParams(lp);
            chips[i] = chip;
            line.addView(chip);
        }
        col.addView(chipGrid);
        paintChips(chips, presets, sel[0]);

        col.addView(label("接口地址"));
        col.addView(endpoint);

        col.addView(label("模型名称"));
        col.addView(model);

        col.addView(label("API Key"));
        col.addView(key);

        TextView note = tv("Key 只存在这台手机里。没网、没填 Key 或 AI 失败时，自动用手机本地识别。",
                15, GREY, false);
        note.setGravity(Gravity.LEFT);
        note.setPadding(0, dp(14), 0, 0);
        col.addView(note);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);

        TextView test = action("测试 AI", 20, PRIMARY, 0, PRIMARY);
        test.setOnClickListener(v -> {
            boolean hasKey = saveSettings(sel[0], online, endpoint, model, key);
            if (!hasKey) {
                toast("先填 API Key");
                return;
            }
            runAiTest();
        });

        TextView save = action("保存", 21, Color.WHITE, PRIMARY, 0);
        save.setOnClickListener(v -> {
            saveSettings(sel[0], online, endpoint, model, key);
            toast("已保存");
            showHome();
        });

        bar.addView(test, new LinearLayout.LayoutParams(0, dp(66), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, dp(66), 1.1f);
        saveLp.leftMargin = dp(10);
        bar.addView(save, saveLp);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(26);
        col.addView(bar, barLp);
    }

    /** 朗读区块：手机自带 / 云端语音，两套配置互不干扰 */
    private void buildTtsSection(LinearLayout col) {
        col.addView(label("朗读方式"));

        ttsModeSel = prefs.ttsMode();
        ttsProviderSel = prefs.ttsProvider();
        ttsUiLocal = !"cloud".equals(ttsModeSel);

        final String[] modeIds = {"local", "cloud"};
        final String[] modeNames = {"手机自带", "云端语音"};

        ttsModeChips = new TextView[2];
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 2; i++) {
            final String id = modeIds[i];
            TextView chip = tv(modeNames[i], 17, INK, true);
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
            if (i > 0) lp.leftMargin = dp(10);
            modeRow.addView(chip);
        }
        LinearLayout.LayoutParams modeRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        modeRowLp.topMargin = dp(8);
        col.addView(modeRow, modeRowLp);
        paintToggles(ttsModeChips, ttsUiLocal ? 0 : 1);

        ttsStatusView = tv("", 16, GREY, false);
        ttsStatusView.setPadding(0, dp(12), 0, dp(6));
        col.addView(ttsStatusView);

        /* ---------- 手机自带 ---------- */
        ttsLocalBox = new LinearLayout(this);
        ttsLocalBox.setOrientation(LinearLayout.VERTICAL);
        ttsLocalBox.setVisibility(ttsUiLocal ? View.VISIBLE : View.GONE);

        ttsDetailView = tv(tts == null ? "" : tts.detail(), 12, GREY, false);
        ttsDetailView.setPadding(0, 0, 0, dp(8));
        ttsLocalBox.addView(ttsDetailView);

        LinearLayout localBar = new LinearLayout(this);
        localBar.setOrientation(LinearLayout.HORIZONTAL);

        TextView sysSet = action("语音设置", 18, PRIMARY, 0, PRIMARY);
        sysSet.setOnClickListener(v -> {
            if (!Tts.openSettings(this)) toast("打不开系统语音设置");
        });
        localBar.addView(sysSet, new LinearLayout.LayoutParams(0, dp(54), 1f));

        if (tts != null && tts.isFailed()) {
            TextView data = action("下载语音包", 18, WARN, 0, WARN);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, dp(54), 1f);
            dLp.leftMargin = dp(10);
            data.setOnClickListener(v -> {
                if (!Tts.openInstallData(this)) toast("打不开下载页");
            });
            localBar.addView(data, dLp);
        }
        ttsLocalBox.addView(localBar);

        TextView localNote = tv("不联网、不花钱。听不到声音时，先按音量键把媒体音量调大。", 14, GREY, false);
        localNote.setPadding(0, dp(8), 0, 0);
        ttsLocalBox.addView(localNote);
        col.addView(ttsLocalBox);

        /* ---------- 云端语音 ---------- */
        ttsCloudBox = new LinearLayout(this);
        ttsCloudBox.setOrientation(LinearLayout.VERTICAL);
        ttsCloudBox.setVisibility(ttsUiLocal ? View.GONE : View.VISIBLE);

        ttsEndpointField = field(prefs.ttsEndpoint(), InputType.TYPE_TEXT_VARIATION_URI);
        ttsModelField = field(prefs.ttsModel(), InputType.TYPE_CLASS_TEXT);
        ttsVoiceField = field(prefs.ttsVoice(), InputType.TYPE_CLASS_TEXT);
        ttsKeyField = field(prefs.ttsKeyRaw(), InputType.TYPE_TEXT_VARIATION_PASSWORD);

        ttsCloudBox.addView(label("语音服务商"));
        final List<Providers.Preset> speech = Providers.speech();
        final TextView[] spChips = new TextView[speech.size()];
        LinearLayout spRow = new LinearLayout(this);
        spRow.setOrientation(LinearLayout.HORIZONTAL);
        spRow.setPadding(0, dp(8), 0, dp(2));

        for (int i = 0; i < speech.size(); i++) {
            final Providers.Preset p = speech.get(i);
            TextView chip = tv(p.label, 15, INK, true);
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
            if (i > 0) lp.leftMargin = dp(10);
            spRow.addView(chip);
        }
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        ttsCloudBox.addView(spRow, spLp);
        paintChips(spChips, speech, ttsProviderSel);

        ttsCloudBox.addView(label("接口地址"));
        ttsCloudBox.addView(ttsEndpointField);
        ttsCloudBox.addView(label("模型"));
        ttsCloudBox.addView(ttsModelField);
        ttsCloudBox.addView(label("音色"));
        ttsCloudBox.addView(ttsVoiceField);
        ttsCloudBox.addView(label("语音 Key（留空则用上面识别那个）"));
        ttsCloudBox.addView(ttsKeyField);

        TextView cloudNote = tv("智谱 glm-tts 音色：tongtong（女，默认）、chuichui、xiaochen、jam、kazi、douji、luodo。\n"
                + "按字符计费（约 2 元/万字符），同一句话合成过就缓存，不重复扣费。云端失败会自动改用手机朗读。",
                13, GREY, false);
        cloudNote.setPadding(0, dp(10), 0, 0);
        ttsCloudBox.addView(cloudNote);
        col.addView(ttsCloudBox);

        ttsKeyField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable s) {
                refreshTtsStatus();
            }
        });

        TextView preview = action("试听一句", 19, PRIMARY, 0, PRIMARY);
        preview.setOnClickListener(v -> previewTts());
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        pLp.topMargin = dp(14);
        col.addView(preview, pLp);

        refreshTtsStatus();
    }

    private void paintToggles(TextView[] chips, int on) {
        for (int i = 0; i < chips.length; i++) {
            boolean sel = i == on;
            chips[i].setBackground(round(sel ? PRIMARY : Color.WHITE, dp(10),
                    sel ? 0 : LINE, dp(2)));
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
            chips[i].setBackground(round(on ? PRIMARY : Color.WHITE, dp(10),
                    on ? 0 : LINE, dp(2)));
            chips[i].setTextColor(on ? Color.WHITE : INK);
        }
    }

    private boolean saveSettings(String provider, Switch online, EditText endpoint,
                                 EditText model, EditText key) {
        String k = key.getText().toString().trim();
        prefs.setProvider(provider);
        prefs.setOnlineEnabled(online.isChecked());
        prefs.setEndpoint(endpoint.getText().toString().trim());
        prefs.setModel(model.getText().toString().trim());
        prefs.setApiKey(k);

        saveTtsFields();
        return !k.isEmpty();
    }

    private void saveTtsFields() {
        prefs.setTtsMode(ttsModeSel);
        prefs.setTtsProvider(ttsProviderSel);
        if (ttsEndpointField != null) prefs.setTtsEndpoint(ttsEndpointField.getText().toString());
        if (ttsModelField != null) prefs.setTtsModel(ttsModelField.getText().toString());
        if (ttsVoiceField != null) prefs.setTtsVoice(ttsVoiceField.getText().toString());
        if (ttsKeyField != null) prefs.setTtsKey(ttsKeyField.getText().toString());
        ttsUiLocal = !"cloud".equals(ttsModeSel);
    }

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
                            .append("　单价 ").append(fmt(it.price))
                            .append("　数量 ").append(it.qty).append("\n");
                }
                sb.append("\n样张标准答案是 2 行：螺丝 10×2，角钢 5×4。");
                body = sb.toString();
                ok = true;
            } catch (Exception e) {
                body = e.getMessage() == null ? e.toString() : e.getMessage();
                ok = false;
            }

            final String text = body;
            final boolean pass = ok;
            runOnUiThread(() -> {
                wait.dismiss();
                showResult(pass ? "测试通过" : "测试没通过", text);
            });
        });
    }

    private Dialog waiting(String text) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(28), dp(24), dp(28), dp(24));
        box.setBackground(round(Color.WHITE, dp(16), 0, 0));
        box.addView(tv(text, 20, INK, true));

        d.setContentView(box);
        d.setCancelable(false);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(dp(260), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return d;
    }

    private void showResult(String heading, String body) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(20), dp(22), dp(16));
        box.setBackground(round(Color.WHITE, dp(18), 0, 0));

        box.addView(title(heading, 22));

        TextView text = tv(body, 16, INK, false);
        text.setGravity(Gravity.LEFT);
        text.setTextIsSelectable(true);
        text.setLineSpacing(dp(4), 1f);

        ScrollView sc = new ScrollView(this);
        sc.addView(text);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
        scLp.topMargin = dp(12);
        box.addView(sc, scLp);

        TextView close = action("知道了", 19, Color.WHITE, PRIMARY, 0);
        close.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        closeLp.topMargin = dp(12);
        box.addView(close, closeLp);

        d.setContentView(box);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.9);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private TextView label(String s) {
        TextView t = tv(s, 16, GREY, false);
        t.setGravity(Gravity.LEFT);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    private EditText field(String value, int variation) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextSize(17);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        return e;
    }

    /* ==================== 语音 ==================== */

    private void initTts() {
        if (tts != null) tts.shutdown();
        tts = new Tts(this, new Tts.Listener() {
            @Override
            public void onReady() {
                refreshTtsStatus();
                if (ttsDetailView != null) ttsDetailView.setText(tts.detail());
            }

            @Override
            public void onFailed(String reason) {
                refreshTtsStatus();
                if (ttsDetailView != null) ttsDetailView.setText(tts.detail());
                if (screen == Screen.CONFIRM && !ttsWarned) {
                    ttsWarned = true;
                    promptTtsFix();
                }
            }

            @Override
            public void onRowStart(int index) {
                highlight(index);
                if (readState == PLAYING) {
                    int p = findPos(index);
                    if (p >= 0) pausedPos = p;
                }
            }

            @Override
            public void onUtterDone(String id) {
                if (id != null && id.equals(lastUtterId)) {
                    highlight(-1);
                    readState = IDLE;
                    paintReplay();
                }
            }
        });
        ttsWarned = false;
    }

    /** 朗读真的不可用时，给一条能走通的路，而不是只弹个 Toast */
    private void promptTtsFix() {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("这台手机朗读不了")
                    .setMessage(tts.status() + "\n\n可以先去系统的语音设置里，把「首选引擎」换成带中文的，或下载中文语音包。装好回来直接再点朗读就行，不用重装。")
                    .setPositiveButton("语音设置", (d, w) -> {
                        if (!Tts.openSettings(this)) toast("打不开系统语音设置");
                    })
                    .setNeutralButton("下载语音包", (d, w) -> {
                        if (!Tts.openInstallData(this)) toast("打不开下载页");
                    })
                    .setNegativeButton("知道了", null)
                    .show();
        } catch (Throwable t) {
            toast("这台手机朗读不了：" + tts.status());
        }
    }

    private String spokenName(QuoteItem it) {
        return "—".equals(it.name) || it.name.isEmpty() ? "名称没认出来" : it.name;
    }

    private String rowText(int index) {
        QuoteItem it = items.get(index);
        return "第" + (index + 1) + "行，" + spokenName(it)
                + "，单价" + fmt(it.price) + "元，数量" + it.qty + "个，合计" + fmt(it.amount()) + "元";
    }

    /** 一句待读内容；row >= 0 表示对应某一行，用来做高亮 */
    private static final class Utter {
        final String text;
        final int row;
        final boolean last;

        Utter(String text, int row, boolean last) {
            this.text = text;
            this.row = row;
            this.last = last;
        }
    }

    private void speakRows() {
        if (items.isEmpty()) {
            toast("还没有内容");
            return;
        }
        List<Utter> list = new ArrayList<>();
        if (lastWasLocal) {
            list.add(new Utter("注意，这次没连上，是手机自己认的，可能认错，仔细听。", -1, false));
        }
        for (int i = 0; i < items.size(); i++) {
            list.add(new Utter(rowText(i), i, false));
        }
        list.add(new Utter("一共" + fmt(total()) + "元。都对吗？", -1, true));
        play(list);
    }

    private void speakRow(int index) {
        if (index < 0 || index >= items.size()) return;
        List<Utter> one = new ArrayList<>();
        one.add(new Utter(rowText(index), index, true));
        play(one);
    }

    /** 设置页的“试听一句”：先落盘当前输入，保证试的就是眼前填的 */
    private void previewTts() {
        saveTtsFields();
        List<Utter> one = new ArrayList<>();
        one.add(new Utter("这是一句测试朗读。如果听到这句话，说明朗读正常。", -1, true));
        play(one);
    }

    private void onReplayClick() {
        if (readState == PLAYING) {
            pauseRead();
        } else if (readState == PAUSED) {
            resumeRead();
        } else {
            speakRows();
        }
    }

    private void play(List<Utter> list) {
        playFrom(list, 0);
    }

    private void playFrom(List<Utter> list, int start) {
        stopSound();
        readList = list;
        pausedPos = Math.max(0, Math.min(start, list.size() - 1));
        readState = PLAYING;
        paintReplay();
        final int my = speakJob;
        if (prefs.ttsCloud()) {
            cloudPlay(list, pausedPos, my);
        } else {
            localPlay(list, pausedPos);
        }
    }

    private void pauseRead() {
        if (readState != PLAYING) return;
        readState = PAUSED;
        stopSound();
        paintReplay();
        toast("已暂停，再点一下继续");
    }

    private void resumeRead() {
        if (readState != PAUSED || readList == null || readList.isEmpty()) return;
        playFrom(readList, pausedPos);
    }

    private void paintReplay() {
        if (replayBtn == null) return;
        if (readState == PLAYING) replayBtn.setText("暂停");
        else if (readState == PAUSED) replayBtn.setText("继续");
        else replayBtn.setText("总体朗读");
    }

    /** 手机自带朗读；start 之前的不读 */
    private void localPlay(List<Utter> list, int start) {
        if (tts.isFailed()) {
            readState = IDLE;
            paintReplay();
            if (!ttsWarned) {
                ttsWarned = true;
                promptTtsFix();
            } else {
                toast(tts.status());
            }
            return;
        }
        lastUtterId = null;
        for (int i = start; i < list.size(); i++) {
            Utter u = list.get(i);
            String id = u.row >= 0 ? "row" + u.row : (u.last ? "total" : "note" + i);
            lastUtterId = id;
            tts.say(u.text, id, i == start);
        }
    }

    /** 云端朗读：一句合成完再下一句，避免抢播放 */
    private void cloudPlay(final List<Utter> list, final int index, final int my) {
        if (my != speakJob) return;
        if (index >= list.size()) {
            highlight(-1);
            readState = IDLE;
            paintReplay();
            return;
        }
        final Utter u = list.get(index);
        pausedPos = index;
        if (u.row >= 0) highlight(u.row);
        cloud.speak(prefs.ttsEndpoint(), prefs.ttsKey(), prefs.ttsModel(), prefs.ttsVoice(), u.text,
                () -> {
                    if (my == speakJob) cloudPlay(list, index + 1, my);
                },
                msg -> {
                    if (my != speakJob) return;
                    speakJob++;   // 这一轮作废
                    readState = IDLE;
                    paintReplay();
                    if (screen == Screen.SETTINGS) {
                        showCloudError(msg);
                    } else {
                        toast("云端朗读失败，改用手机朗读：" + brief(msg));
                    }
                    localPlay(list, index);
                });
    }

    /** 云端报错给完整原因：429 的服务器原话比“限流”有用得多 */
    private void showCloudError(String msg) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("云端语音没通")
                    .setMessage(msg
                            + "\n\n已经临时改用手机朗读了。常见原因：这个语音模型没有可用额度、Key 没开通它、或者地址/音色写错。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable t) {
            toast(brief(msg));
        }
    }

    private int findPos(int row) {
        if (readList == null) return -1;
        for (int i = 0; i < readList.size(); i++) {
            if (readList.get(i).row == row) return i;
        }
        return -1;
    }

    private static String brief(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        return i > 0 ? s.substring(0, i) : s;
    }

    /** 停掉声音，但不改动 readList / 按钮状态 */
    private void stopSound() {
        speakJob++;
        if (tts != null) tts.stop();
        if (cloud != null) cloud.stop();
        highlight(-1);
    }

    /** 离开这一页时彻底复位 */
    private void stopSpeak() {
        stopSound();
        readState = IDLE;
        readList = null;
        pausedPos = 0;
        lastUtterId = null;
        paintReplay();
    }

    private void highlight(int index) {
        for (int i = 0; i < rowViews.size(); i++) {
            rowViews.get(i).setBackgroundColor(i == index ? SOFT : Color.TRANSPARENT);
        }
        for (int i = 0; i < rowSpeakers.size(); i++) {
            rowSpeakers.get(i).setColorFilter(i == index ? PRIMARY : GREY);
        }
    }

    /* ==================== 通用 ==================== */

    private TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView title(String text, float size) {
        TextView t = tv(text, size, INK, true);
        t.setGravity(Gravity.LEFT);
        return t;
    }

    private TextView action(String text, float size, int color, int bgColor, int strokeColor) {
        TextView t = tv(text, size, color, true);
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        if (bgColor == 0) {
            t.setBackground(round(Color.WHITE, dp(14), strokeColor == 0 ? LINE : strokeColor, dp(2)));
        } else {
            t.setBackground(round(bgColor, dp(14), 0, 0));
        }
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    private GradientDrawable round(int fill, int radius, int stroke, int strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(strokeWidth, stroke);
        return d;
    }

    private int selectableBg() {
        TypedValue out = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            return out.resourceId;
        }
        return 0;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String trimNum(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        return String.format(Locale.US, "%.2f", v);
    }

    private String fmt(double v) {
        return trimNum(v);
    }

    private double total() {
        double s = 0;
        for (QuoteItem it : items) s += it.amount();
        return s;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        switch (screen) {
            case HOME:
                super.onBackPressed();
                break;
            case CONFIRM:
                showCamera();
                break;
            case TABLE:
                showConfirm();
                break;
            default:
                showHome();
                break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 用户可能刚从系统语音设置里装了中文语音包回来，自动再试一次
        if (tts != null && tts.isFailed()) {
            initTts();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        if (cloud != null) {
            cloud.shutdown();
            cloud = null;
        }
    }
}
