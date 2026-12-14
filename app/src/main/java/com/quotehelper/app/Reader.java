package com.quotehelper.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 朗读。
 *
 * 两件事：把一行行明细念给人听，以及念的时候让对应的行亮起来。
 * 状态机是「总体朗读 / 暂停 / 继续」三态，暂停后从停下的那一句接着念。
 *
 * 走哪条路由设置决定：手机自带引擎（离线、免费），或云端语音合成（好听、按字符计费）。
 * 云端失败会当场改用手机朗读，不让用户卡在没声音的地方。
 *
 * 原先这一整套散在 MainActivity 里，和页面跳转混在一起；搬出来后，
 * MainActivity 只在需要的时候喊一声「读这个」「别读了」。
 */
public class Reader {

    /** 需要外面配合的几件事 */
    public interface Host {
        void toast(String s);

        /** 正在设置页（云端报错要弹窗说清楚），还是别的页（一句话带过） */
        boolean isSettingsScreen();

        /** 正在确认页：朗读彻底不可用时，在这里给一次引导 */
        boolean isConfirmScreen();

        /** 语音引擎变了或状态变了，让设置页刷新那一行 */
        void onTtsChanged();
    }

    /* 朗读状态：IDLE 没在读，PLAYING 正在读，PAUSED 暂停中 */
    private static final int IDLE = 0;
    private static final int PLAYING = 1;
    private static final int PAUSED = 2;

    private static final int INK = Ui.INK;
    private static final int GREY = Ui.GREY;
    private static final int PRIMARY = Ui.PRIMARY;
    private static final int SOFT = Ui.SOFT;

    /** 回到前台时自动重连语音引擎的次数与间隔，防止一直失败时反复重试 */
    private static final int TTS_RETRY_MAX = 3;
    private static final long TTS_RETRY_GAP_MS = 60_000L;

    private final Activity act;
    private final Prefs prefs;
    private final CloudTts cloud;
    private final Host host;
    private final List<QuoteItem> items;

    private Tts tts;
    /** 朗读不可用只提醒一次，别每次点都弹 */
    private boolean ttsWarned;
    private int ttsRetries;
    private long lastTtsRetry;

    /** 每开始一轮朗读就加一，用来丢掉上一轮的迟到回调 */
    private int speakJob;

    private int readState = IDLE;
    private List<Utter> readList;
    /** 暂停/继续的起点：readList 的下标 */
    private int pausedPos;
    private String lastUtterId;

    private TextView button;
    private List<LinearLayout> rowViews = Collections.emptyList();
    private List<ImageView> rowSpeakers = Collections.emptyList();
    /** 这次结果是不是本机认的：本机认的要在朗读开头提醒一句 */
    private boolean warnLocal = true;

    public Reader(Activity act, Prefs prefs, CloudTts cloud, List<QuoteItem> items, Host host) {
        this.act = act;
        this.prefs = prefs;
        this.cloud = cloud;
        this.items = items;
        this.host = host;
    }

    /* ==================== 语音引擎 ==================== */

    public Tts tts() {
        return tts;
    }

    public void initTts() {
        if (tts != null) tts.shutdown();
        tts = new Tts(act, new Tts.Listener() {
            @Override
            public void onReady() {
                ttsRetries = 0;
                host.onTtsChanged();
            }

            @Override
            public void onFailed(String reason) {
                host.onTtsChanged();
                if (host.isConfirmScreen() && !ttsWarned) {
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
                    paintButton();
                }
            }

            @Override
            public void onUtterError(String id) {
                // 引擎没读出来：不接这一下的话按钮会永远停在「暂停」
                if (readState != PLAYING) return;
                stop();
                host.toast("朗读出错了，请再点一次");
            }
        });
        host.onTtsChanged();
    }

    /**
     * 用户可能刚从系统语音设置里装了中文语音包回来，回到前台时自动再试一次。
     * 限流：TTS 一直起不来时，每次从相机或分享面板回来都重建一遍引擎，
     * 既白耗电又会把「这台手机朗读不了」反复弹给用户看。
     */
    public void retryIfFailed() {
        if (tts == null || !tts.isFailed()) return;
        if (ttsRetries >= TTS_RETRY_MAX) return;
        if (System.currentTimeMillis() - lastTtsRetry < TTS_RETRY_GAP_MS) return;
        lastTtsRetry = System.currentTimeMillis();
        ttsRetries++;
        initTts();
    }

    public void shutdown() {
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
    }

    /** 朗读真的不可用时，给一条能走通的路，而不是只弹个 Toast */
    private void promptTtsFix() {
        try {
            new AlertDialog.Builder(act)
                    .setTitle("这台手机朗读不了")
                    .setMessage(tts.status() + "\n\n可以先去系统的语音设置里，把「首选引擎」换成带中文的，或下载中文语音包。装好回来直接再点朗读就行，不用重装。")
                    .setPositiveButton("语音设置", (d, w) -> {
                        if (!Tts.openSettings(act)) host.toast("打不开系统语音设置");
                    })
                    .setNeutralButton("下载语音包", (d, w) -> {
                        if (!Tts.openInstallData(act)) host.toast("打不开下载页");
                    })
                    .setNegativeButton("知道了", null)
                    .show();
        } catch (Throwable t) {
            host.toast("这台手机朗读不了：" + tts.status());
        }
    }

    /* ==================== 页面配合 ==================== */

    /**
     * 确认页每次重建都来登记一次：哪几行可以高亮、哪个按钮要显示三态。
     * 视图是新的，朗读状态是旧的，两者靠这一次登记接上。
     */
    public void attachRows(List<LinearLayout> rows, List<ImageView> speakers, TextView replayButton) {
        rowViews = rows == null ? Collections.<LinearLayout>emptyList() : rows;
        rowSpeakers = speakers == null ? Collections.<ImageView>emptyList() : speakers;
        button = replayButton;
        paintButton();
    }

    /* ==================== 对外的几个动作 ==================== */

    /** 读整张表；本机认出来的话，先提醒一句可能认错 */
    public void speakRows(boolean warnLocal) {
        if (items.isEmpty()) {
            host.toast("还没有内容");
            return;
        }
        List<Utter> list = new ArrayList<>();
        if (warnLocal) {
            list.add(new Utter("注意，这次没连上，是手机自己认的，可能认错，仔细听。", -1, false));
        }
        for (int i = 0; i < items.size(); i++) {
            list.add(new Utter(rowText(i), i, false));
        }
        list.add(new Utter("一共" + Ui.fmt(total()) + "元。都对吗？", -1, true));
        play(list);
    }

    /** 只读某一行 */
    public void speakRow(int index) {
        if (index < 0 || index >= items.size()) return;
        List<Utter> one = new ArrayList<>();
        one.add(new Utter(rowText(index), index, true));
        play(one);
    }

    /** 设置页的「试听一句」 */
    public void preview() {
        List<Utter> one = new ArrayList<>();
        one.add(new Utter("这是一句测试朗读。如果听到这句话，说明朗读正常。", -1, true));
        play(one);
    }

    /** 左下角那个按钮：正在读 → 暂停，暂停中 → 继续，否则从头读 */
    public void onButtonClick() {
        if (readState == PLAYING) {
            pause();
        } else if (readState == PAUSED) {
            resume();
        } else {
            speakRows(warnLocal);
        }
    }

    /** 这次是本机认的，朗读开头要提醒用户仔细听 */
    public void setWarnLocal(boolean v) {
        warnLocal = v;
    }

    /** 离开页面时彻底复位 */
    public void stop() {
        stopSound();
        readState = IDLE;
        readList = null;
        pausedPos = 0;
        lastUtterId = null;
        paintButton();
    }

    /* ==================== 状态机 ==================== */

    private void play(List<Utter> list) {
        playFrom(list, 0);
    }

    private void playFrom(List<Utter> list, int start) {
        stopSound();
        readList = list;
        pausedPos = Math.max(0, Math.min(start, list.size() - 1));
        readState = PLAYING;
        paintButton();
        final int my = speakJob;
        if (prefs.ttsCloud()) {
            cloudPlay(list, pausedPos, my);
        } else {
            localPlay(list, pausedPos);
        }
    }

    private void pause() {
        if (readState != PLAYING) return;
        readState = PAUSED;
        stopSound();
        paintButton();
        host.toast("已暂停，再点一下继续");
    }

    private void resume() {
        if (readState != PAUSED || readList == null || readList.isEmpty()) return;
        playFrom(readList, pausedPos);
    }

    private void paintButton() {
        if (button == null) return;
        if (readState == PLAYING) button.setText("暂停");
        else if (readState == PAUSED) button.setText("继续");
        else button.setText("总体朗读");
    }

    /** 停掉声音，但不改动 readList / 按钮状态 */
    private void stopSound() {
        speakJob++;
        if (tts != null) tts.stop();
        if (cloud != null) cloud.stop();
        highlight(-1);
    }

    /** 手机自带朗读；start 之前的不读 */
    private void localPlay(List<Utter> list, int start) {
        if (tts == null || tts.isFailed()) {
            readState = IDLE;
            paintButton();
            if (!ttsWarned) {
                ttsWarned = true;
                promptTtsFix();
            } else {
                host.toast(tts == null ? "朗读还没准备好" : tts.status());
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
            paintButton();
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
                    speakJob++;   // 云端这一轮作废
                    if (host.isSettingsScreen()) {
                        showCloudError(msg);
                    } else {
                        host.toast("云端朗读失败，改用手机朗读：" + brief(msg));
                    }
                    // readState 保持 PLAYING：手机朗读马上接着念，
                    // 按钮不该先跳回「总体朗读」再被用户点一次
                    localPlay(list, index);
                });
    }

    /** 云端报错给完整原因：429 的服务器原话比“限流”有用得多 */
    private void showCloudError(String msg) {
        try {
            new AlertDialog.Builder(act)
                    .setTitle("云端语音没通")
                    .setMessage(msg
                            + "\n\n已经临时改用手机朗读了。常见原因：这个语音模型没有可用额度、Key 没开通它、或者地址/音色写错。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable t) {
            host.toast(brief(msg));
        }
    }

    /* ==================== 内容与高亮 ==================== */

    private String spokenName(QuoteItem it) {
        return "—".equals(it.name) || it.name.isEmpty() ? "名称没认出来" : it.name;
    }

    private String rowText(int index) {
        QuoteItem it = items.get(index);
        return "第" + (index + 1) + "行，" + spokenName(it)
                + "，单价" + Ui.fmt(it.price) + "元，数量" + Ui.fmt(it.qty) + "个，合计" + Ui.fmt(it.amount()) + "元";
    }

    private double total() {
        double s = 0;
        for (QuoteItem it : items) s += it.amount();
        return s;
    }

    private void highlight(int index) {
        for (int i = 0; i < rowViews.size(); i++) {
            rowViews.get(i).setBackgroundColor(i == index ? SOFT : Color.TRANSPARENT);
        }
        for (int i = 0; i < rowSpeakers.size(); i++) {
            rowSpeakers.get(i).setColorFilter(i == index ? PRIMARY : GREY);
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
}
