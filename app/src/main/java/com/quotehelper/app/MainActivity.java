package com.quotehelper.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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

    private static final int INK = Ui.INK;
    private static final int GREY = Ui.GREY;
    private static final int PRIMARY = Ui.PRIMARY;
    private static final int GREEN = Ui.GREEN;
    private static final int LINE = Ui.LINE;
    private static final int BG = Ui.BG;
    private static final int SOFT = Ui.SOFT;
    private static final int WARN = Ui.WARN;

    /**
     * BUSY 是「正在识别」那一屏。它必须算一个独立状态：
     * 否则从相册进来的识别途中按返回键，screen 还停在 HOME，
     * onBackPressed 会走 super 直接把 App 关掉。
     */
    private enum Screen {HOME, CAMERA, CONFIRM, TABLE, SETTINGS, BUSY}

    private Screen screen = Screen.HOME;
    private LinearLayout root;
    /** 搭界面的那套小工具（文字、按钮、圆角、dp 换算） */
    private Ui ui;

    private final List<QuoteItem> items = new ArrayList<>();
    private final List<LinearLayout> rowViews = new ArrayList<>();
    private final List<ImageView> rowSpeakers = new ArrayList<>();

    private File pendingPhoto;
    private Prefs prefs;
    private CloudTts cloud;
    /** 朗读：读整张表、读某一行、暂停继续、读的时候高亮 */
    private Reader reader;

    /** 设置页（识别与朗读两套配置）；离开页面时由它负责把填的东西存下来 */
    private SettingsPage settings;

    /** 每次开始识别就加一，用来丢掉“已经离开页面才回来的”结果 */
    private int job = 0;

    /** 这次结果是不是本机认的：本机认的要额外提醒，避免用户把错表发出去 */
    private boolean lastWasLocal = true;

    /** AI 出现 401/403/余额这类硬失败后，暂停调用半小时，避免每次都白等 */
    private long onlineSkipUntil = 0;
    private boolean authToastShown = false;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        ui = new Ui(this);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        setContentView(root);

        cloud = new CloudTts(this);
        reader = new Reader(this, prefs, cloud, items, new Reader.Host() {
            @Override
            public void toast(String s) {
                MainActivity.this.toast(s);
            }

            @Override
            public boolean isSettingsScreen() {
                return screen == Screen.SETTINGS;
            }

            @Override
            public boolean isConfirmScreen() {
                return screen == Screen.CONFIRM;
            }

            @Override
            public void onTtsChanged() {
                if (settings != null) settings.setTts(reader.tts());
            }
        });
        reader.initTts();

        settings = new SettingsPage(this, ui, prefs, reader.tts(), cloud, pool, new SettingsPage.Host() {
            @Override
            public void toast(String s) {
                MainActivity.this.toast(s);
            }

            @Override
            public boolean isGone() {
                return MainActivity.this.isGone();
            }

            @Override
            public void previewTts() {
                // 先落盘眼前填的，保证试的就是当前这套配置
                settings.save();
                reader.preview();
            }

            @Override
            public void onSaved() {
                showHome();
            }
        });
        pool.execute(() -> {
            CacheCleaner.sweep(getCacheDir());
            LocalOcr.warmup(getApplicationContext());
        });
        showHome();
    }

    /* ==================== 首页：只有三行字 ==================== */

    private void showHome() {
        screen = Screen.HOME;
        job++;
        reader.stop();
        items.clear();
        root.removeAllViews();

        addHomeItem("拍照识别", 46, v -> showCamera());
        addHomeItem("相册导入识别", 38, v -> openGallery());
        addHomeItem("设置", 34, v -> showSettings());
    }

    private void addHomeItem(String text, float size, View.OnClickListener l) {
        TextView t = ui.tv(text, size, INK, true);
        t.setBackgroundResource(ui.selectableBg());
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
        bar.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0);

        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(INK);
        back.setContentDescription("返回");
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setPadding(ui.dp(13), ui.dp(13), ui.dp(13), ui.dp(13));
        back.setBackgroundResource(ui.selectableBg());
        back.setOnClickListener(v -> onBack.run());

        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));
        return bar;
    }

    /* ==================== 拍照页：四个大字 + 返回 ==================== */

    private void showCamera() {
        screen = Screen.CAMERA;
        job++;
        reader.stop();
        root.removeAllViews();

        root.addView(pageHeader(this::showHome));

        TextView t = ui.tv("拍照识别", 56, INK, true);
        t.setBackgroundResource(ui.selectableBg());
        t.setOnClickListener(v -> startCamera());
        root.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void showBusy(String text) {
        screen = Screen.BUSY;
        root.removeAllViews();
        TextView t = ui.tv(text, 48, INK, true);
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
            if (requestCode == REQ_CAMERA && pendingPhoto != null) {
                // 取消或拍摄失败：相机已经建好的那个空文件留着只会白占地方
                pendingPhoto.delete();
                pendingPhoto = null;
            }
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
                        if (isGone()) return;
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
                        drop(bmp);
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
                    } else if (isModelProblem(onlineErr)) {
                        // 模型名写错，重试一百次也是同一个 400
                        onlineSkipUntil = System.currentTimeMillis() + 30 * 60 * 1000L;
                        if (!authToastShown) {
                            authToastShown = true;
                            runOnUiThread(() -> toast("设置里的模型名不对，先改用手机识别"));
                        }
                    }
                }
            }

            final String err = onlineErr;
            LocalOcr.recognize(MainActivity.this, bmp, new LocalOcr.Callback() {
                @Override
                public void onResult(List<QuoteItem> its, String rawText) {
                    drop(bmp);
                    if (OcrParser.looksUnreadable(its)) {
                        fail(my, err, rawText, useOnline, null);
                    } else {
                        success(my, its, err == null ? "本机识别" : "本机识别（AI 没成功）");
                    }
                }

                @Override
                public void onError(Exception e) {
                    drop(bmp);
                    fail(my, err, "", useOnline, "手机本地识别出错：" + brief(e.getMessage()));
                }
            });
        });
    }

    /**
     * 识别完就把大图还回去。
     * 1600 长边的 ARGB_8888 大约 8MB，连拍几张都不放手的话老手机很快吃紧。
     */
    private static void drop(Bitmap b) {
        if (b != null && !b.isRecycled()) {
            try {
                b.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 401/403/余额不足：属于“配置或额度”问题，重试也没用 */
    private static boolean isAuthProblem(String msg) {
        if (msg == null) return false;
        return msg.contains("HTTP 401") || msg.contains("HTTP 403")
                || msg.contains("余额") || msg.contains("实名")
                || msg.contains("未开通") || msg.contains("无权");
    }

    /** 模型编码不存在（智谱错误码 1211），改设置之前一直会是同一个 400 */
    private static boolean isModelProblem(String msg) {
        return msg != null && (msg.contains("1211") || msg.contains("模型不存在"));
    }

    private void success(int my, List<QuoteItem> its, String source) {
        if (my != job) return;
        runOnUiThread(() -> {
            if (my != job || isGone()) return;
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
            if (my != job || isGone()) return;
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
        reader.stop();
        root.removeAllViews();

        root.addView(pageHeader(this::showCamera));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(12));
        root.addView(col, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        col.addView(ui.title("核对一下", 26));

        TextView hint = ui.tv("点下面的『总体朗读』听一遍，哪一行不对就点那一行", 17, GREY, false);
        hint.setGravity(Gravity.LEFT);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = ui.dp(6);
        hintLp.bottomMargin = ui.dp(10);
        col.addView(hint, hintLp);

        if (lastWasLocal) {
            TextView warn = ui.tv("这次没连上 AI，是本机认的，可能认错", 16, WARN, true);
            warn.setGravity(Gravity.LEFT);
            warn.setPadding(0, 0, 0, ui.dp(10));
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
            if (i < items.size() - 1) list.addView(ui.divider());
        }

        TextView addRow = ui.tv("加一行", 18, GREY, false);
        addRow.setPadding(0, ui.dp(12), 0, ui.dp(4));
        addRow.setOnClickListener(v -> {
            items.add(new QuoteItem("", 0, 1));
            showConfirm();
            root.postDelayed(() -> openEdit(items.size() - 1), 120);
        });
        col.addView(addRow);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, ui.dp(12), 0, 0);

        TextView replay = ui.action("总体朗读", 21, INK, 0, LINE);
        replay.setOnClickListener(v -> reader.onButtonClick());

        TextView ok = ui.action("都对，做表", 22, Color.WHITE, GREEN, 0);
        ok.setOnClickListener(v -> {
            if (items.isEmpty()) {
                toast("还没有内容");
                return;
            }
            showTable();
        });

        bar.addView(replay, new LinearLayout.LayoutParams(0, ui.dp(76), 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, ui.dp(76), 1.2f);
        okLp.leftMargin = ui.dp(10);
        bar.addView(ok, okLp);

        col.addView(bar);

        // 视图是刚搭的，朗读状态还在；登记一次，让按钮文字和高亮能对上
        reader.setWarnLocal(lastWasLocal);
        reader.attachRows(rowViews, rowSpeakers, replay);
    }

    private LinearLayout buildRow(int index) {
        QuoteItem it = items.get(index);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(4), ui.dp(14), ui.dp(4), ui.dp(14));
        row.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView name = ui.tv(it.name, 30, INK, true);
        name.setGravity(Gravity.LEFT);
        TextView calc = ui.tv(Ui.fmt(it.price) + "元 × " + Ui.fmt(it.qty) + " = " + Ui.fmt(it.amount()) + "元", 21, GREY, false);
        calc.setGravity(Gravity.LEFT);
        calc.setPadding(0, ui.dp(4), 0, 0);

        left.addView(name);
        left.addView(calc);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 这里原来还有一个「改」字按钮，但整行都能点，它点了也只是多一次跳转，
        // 反而挡在喇叭旁边。现在点行内任意位置都会弹出带 −/+ 的编辑框。

        ImageView speaker = new ImageView(this);
        speaker.setImageResource(R.drawable.ic_speaker);
        speaker.setColorFilter(GREY);
        speaker.setContentDescription("朗读第 " + (index + 1) + " 行");
        speaker.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        speaker.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        speaker.setBackgroundResource(ui.selectableBg());
        speaker.setOnClickListener(v -> reader.speakRow(index));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56));
        spLp.leftMargin = ui.dp(2);
        row.addView(speaker, spLp);
        rowSpeakers.add(speaker);

        row.setOnClickListener(v -> openEdit(index));
        return row;
    }

    /* ==================== 改一行 ==================== */

    private void openEdit(int index) {
        if (index < 0 || index >= items.size()) return;
        reader.stop();

        QuoteItem it = items.get(index);
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(20));
        box.setBackground(ui.round(Color.WHITE, ui.dp(20), 0, 0));

        box.addView(ui.title("改第 " + (index + 1) + " 行", 24));

        TextView nameLabel = ui.tv("名称", 16, GREY, false);
        nameLabel.setGravity(Gravity.LEFT);
        nameLabel.setPadding(0, ui.dp(14), 0, ui.dp(6));
        box.addView(nameLabel);

        EditText name = new EditText(this);
        name.setText("—".equals(it.name) ? "" : it.name);
        name.setTextSize(26);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(name);

        EditText price = ui.numberInput(it.price);
        EditText qty = ui.numberInput(it.qty);
        price.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        qty.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        box.addView(stepper("单价（元）", price));
        box.addView(stepper("数量", qty));

        TextView totalView = ui.tv("合计：" + Ui.fmt(it.amount()) + " 元", 21, INK, true);
        totalView.setGravity(Gravity.LEFT);
        totalView.setPadding(0, ui.dp(14), 0, ui.dp(16));
        box.addView(totalView);

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                totalView.setText("合计：" + Ui.fmt(num(price) * num(qty)) + " 元");
            }
        };
        price.addTextChangedListener(watcher);
        qty.addTextChangedListener(watcher);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);

        TextView del = ui.action("删掉这行", 19, WARN, 0xFFFDF1EC, 0);
        del.setOnClickListener(v -> {
            items.remove(index);
            d.dismiss();
            if (items.isEmpty()) {
                showCamera();
            } else {
                showConfirm();
            }
        });

        TextView save = ui.action("改好了", 19, Color.WHITE, PRIMARY, 0);
        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            double p = Math.max(0, num(price));
            double q = Math.max(0, num(qty));
            items.set(index, new QuoteItem(n.isEmpty() ? "—" : n, p, q));
            d.dismiss();
            showConfirm();
            root.postDelayed(() -> reader.speakRow(index), 300);
        });

        bar.addView(del, new LinearLayout.LayoutParams(0, ui.dp(62), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, ui.dp(62), 1.2f);
        saveLp.leftMargin = ui.dp(10);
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

    private LinearLayout stepper(String label, EditText input) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView l = ui.tv(label, 16, GREY, false);
        l.setGravity(Gravity.LEFT);
        l.setPadding(0, ui.dp(14), 0, ui.dp(6));
        box.addView(l);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView minus = stepBtn("−");
        TextView plus = stepBtn("＋");

        minus.setOnClickListener(v -> adjust(input, -1));
        plus.setOnClickListener(v -> adjust(input, 1));

        row.addView(minus, new LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)));
        row.addView(input, new LinearLayout.LayoutParams(0, ui.dp(64), 1f));
        row.addView(plus, new LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)));

        box.addView(row);
        return box;
    }

    private TextView stepBtn(String s) {
        TextView t = ui.tv(s, 32, INK, true);
        t.setBackground(ui.round(0xFFF8F7F3, ui.dp(14), LINE, ui.dp(2)));
        return t;
    }

    /** 加减号：一次一档，不往负数走。小数原样保留，1.5 加一档是 2.5。 */
    private void adjust(EditText input, int delta) {
        double v = Math.max(0, num(input) + delta);
        input.setText(Ui.trimNum(v));
        input.setSelection(input.getText().length());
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
        reader.stop();
        root.removeAllViews();

        root.addView(pageHeader(this::showConfirm));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(20));
        root.addView(col, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        col.addView(ui.title("报价表", 30));

        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);

        // 表格必须能滚：十来行的单子放进固定高度里会被压扁甚至截断，
        // 而这一页是「发出去之前最后看一眼」的地方，看不全比看错更糟。
        ScrollView sc = new ScrollView(this);
        sc.addView(table);

        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = ui.dp(10);
        col.addView(sc, scLp);

        table.addView(tableRow("品名", "单价", "数量", "合计", true));
        table.addView(ui.divider());

        for (int i = 0; i < items.size(); i++) {
            QuoteItem it = items.get(i);
            table.addView(tableRow(it.name, Ui.fmt(it.price) + "元", Ui.fmt(it.qty),
                    Ui.fmt(it.amount()) + "元", false));
            if (i < items.size() - 1) table.addView(ui.divider());
        }

        table.addView(ui.divider());

        LinearLayout totalRow = new LinearLayout(this);
        totalRow.setOrientation(LinearLayout.HORIZONTAL);
        totalRow.setGravity(Gravity.CENTER_VERTICAL);
        totalRow.setPadding(0, ui.dp(18), 0, ui.dp(18));

        TextView totalLabel = ui.tv("总计", 22, INK, true);
        totalLabel.setGravity(Gravity.LEFT);
        TextView totalValue = ui.tv(Ui.fmt(total()) + " 元", 36, INK, true);
        totalValue.setGravity(Gravity.RIGHT);

        totalRow.addView(totalLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        totalRow.addView(totalValue);
        col.addView(totalRow);

        TextView share = ui.action("发到微信", 26, Color.WHITE, PRIMARY, 0);
        share.setOnClickListener(v -> shareXlsx());
        col.addView(share, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(80)));
    }

    private LinearLayout tableRow(String a, String b, String c, String d, boolean header) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, ui.dp(header ? 10 : 14), 0, ui.dp(header ? 10 : 14));

        // 品名一列表头和数据行都加粗：它是这一行最该被看见的信息
        row.addView(ui.cell(a, header ? 16 : 21, header ? GREY : INK, true, 0.34f, Gravity.LEFT));
        row.addView(ui.cell(b, header ? 16 : 20, header ? GREY : INK, header, 0.22f, Gravity.CENTER));
        row.addView(ui.cell(c, header ? 16 : 20, header ? GREY : INK, header, 0.16f, Gravity.CENTER));
        row.addView(ui.cell(d, header ? 16 : 20, header ? GREY : INK, header, 0.28f, Gravity.RIGHT));

        return row;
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
        reader.stop();
        root.removeAllViews();

        root.addView(pageHeader(this::showHome));
        root.addView(settings.build(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /* ==================== 语音 ==================== */

    /* ==================== 通用 ==================== */

    private double total() {
        double s = 0;
        for (QuoteItem it : items) s += it.amount();
        return s;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 报错常常好几行，弹窗里只留第一行就够了 */
    private static String brief(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        return i > 0 ? s.substring(0, i) : s;
    }

    /**
     * Activity 已经不在了。异步结果（识别、合成、测试）晚到时必须先问这一句，
     * 否则在已销毁的窗口上 show() 一个 Dialog 会直接抛 BadTokenException 把 App 带走。
     */
    private boolean isGone() {
        return isFinishing() || isDestroyed();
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
            case CAMERA:
                showHome();
                break;
            case SETTINGS:
                // 填了东西就走，别让用户因为忘了点「保存」而白填
                if (settings != null && settings.save()) {
                    toast("已保存");
                }
                showHome();
                break;
            case BUSY:
            default:
                showHome();
                break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 用户可能刚从系统语音设置里装了中文语音包回来，自动再试一次
        if (reader != null) reader.retryIfFailed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
        if (reader != null) {
            reader.shutdown();
            reader = null;
        }
        if (cloud != null) {
            cloud.shutdown();
            cloud = null;
        }
        LocalOcr.close();
    }
}
