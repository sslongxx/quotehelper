package com.quotehelper.app;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 缓存清理。
 *
 * 拍照、相册导入、云端语音合成都会往 cacheDir 里写文件，而这些文件只在一个流程里用一次。
 * 没人管的话，几十张照片加几十段音频能把手机存储慢慢吃光，而且用户毫无察觉。
 */
public final class CacheCleaner {

    /** 超过这个时间的临时文件直接删 */
    private static final long KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    /** 合成音频最多留这么多个（和 CloudTts 的内存缓存上限一致） */
    private static final int KEEP_TTS = 24;

    private CacheCleaner() {}

    /**
     * 启动时清一次。
     * 这些文件都是一次性的，启动时还没有任何流程在进行，清掉不会打断谁。
     */
    public static void sweep(File cacheDir) {
        if (cacheDir == null) return;
        pruneOld(new File(cacheDir, "images"));
        pruneOld(new File(cacheDir, "files"));
        pruneTts(cacheDir);
    }

    private static void pruneOld(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        long now = System.currentTimeMillis();
        for (File f : fs) {
            if (f.isFile() && now - f.lastModified() > KEEP_MS) delete(f);
        }
    }

    private static void pruneTts(File cacheDir) {
        File[] fs = cacheDir.listFiles((d, name) -> name.startsWith("tts_") && name.endsWith(".wav"));
        if (fs == null) return;

        long now = System.currentTimeMillis();
        List<File> alive = new ArrayList<>();
        for (File f : fs) {
            if (now - f.lastModified() > KEEP_MS) delete(f);
            else alive.add(f);
        }
        if (alive.size() <= KEEP_TTS) return;

        Collections.sort(alive, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());   // 新的排前面
            }
        });
        for (int i = KEEP_TTS; i < alive.size(); i++) delete(alive.get(i));
    }

    private static void delete(File f) {
        try {
            f.delete();
        } catch (Throwable ignored) {
        }
    }
}
