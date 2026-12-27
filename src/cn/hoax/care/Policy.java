package cn.hoax.care;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/** Conservative rules shared by scan and confirmation-time verification. */
final class Policy {
    private static final String[] ESSENTIAL_NAMES = {
        "onstar", "安吉星", "buick", "别克", "chevrolet", "saic", "gm.vehicle", "vehicle",
        "canbus", "can.box", "com.gm.", "headunit", "车机", "行车", "倒车", "controlcenter",
        "launcher", "桌面", "nisa", "bluetooth", "蓝牙", "mcu", "recorder", "记录仪",
        "carplay", "carlife", "android.auto", "inputmethod", "keyboard", "输入法", "vpn"
    };
    private static final String[] MEDIA_NAMES = {
        "music", "audio", "sound", "音乐", "播放器", "player", "poweramp", "maxmpz", "酷狗", "kugou",
        "spotify", "酷我", "kuwo", "汽水", "收音", "radio", "蜻蜓", "fm.", "media"
    };
    private static final String[] NAVIGATION_NAMES = {
        "navi", "地图", "导航", "map", "gps", "高德", "凯立德", "waze", "定位"
    };

    static boolean protectedName(String description) {
        return role(description,false,false,false)!=Role.NORMAL;
    }

    enum Role { ESSENTIAL, MUSIC, NAVIGATION, NORMAL }
    enum Audio { IDLE, PLAYING, UNKNOWN }
    enum Outcome { ENDED, REMAINING, UNKNOWN, SKIPPED }

    // Only this specific Poweramp component is known to listen for headset controls when idle.
    static boolean musicService(String owner,String className) {
        if (className==null) return false;
        if ("com.maxmpz.audioplayer".equals(owner) &&
                className.equals("com.maxmpz.audioplayer.player.HeadsetMicroService")) return true;
        String name=className.substring(className.lastIndexOf('.')+1);
        return name.equals("PlayerService") || name.equals("PlaybackService")
                || name.equals("MusicPlaybackService") || name.equals("MusicPlayerService")
                || name.equals("MediaPlaybackService") || name.equals("MusicService")
                || name.equals("AudioPlayerService") || name.equals("AudioPlaybackService");
    }

    /** Missing evidence on an OEM-restricted process list must never count as success. */
    static Outcome outcome(boolean requested,boolean present,boolean reliable) {
        if (present) return Outcome.REMAINING;
        if (!reliable) return Outcome.UNKNOWN;
        return requested ? Outcome.ENDED : Outcome.SKIPPED;
    }

    private static boolean matches(String key,String[] words) {
        for (String word : words) if (key.contains(word)) return true;
        return false;
    }

    static Role role(String description, boolean critical, boolean music, boolean navigation) {
        String key = description.toLowerCase(Locale.US);
        if (critical) return Role.ESSENTIAL;
        // A localized label can contain the word “车机” even for a normal Poweramp install.
        if (key.startsWith("com.maxmpz.audioplayer ")) return Role.MUSIC;
        if (matches(key,ESSENTIAL_NAMES)) return Role.ESSENTIAL;
        // ES also ships a media viewer in some builds. Keep system and service locks above.
        if (key.startsWith("com.estrongs.android.pop ") || key.startsWith("com.estrongs.android.pop.")
                || key.startsWith("com.estrongs.android.pop_pro ") || key.startsWith("com.estrongs.android.tv.")
                || key.equals("com.estrongs.android.pop")) return Role.NORMAL;
        if (navigation || matches(key,NAVIGATION_NAMES)) return Role.NAVIGATION;
        if (music || matches(key,MEDIA_NAMES)) return Role.MUSIC;
        return Role.NORMAL;
    }

    /** The saved protection choice and momentary process state are independent. */
    static final class Task {
        final Role role;
        final boolean canToggle, autoRole, protectedApp, quick, followUp;
        final String lock, detail;

        Task(Role role, boolean manual, boolean exempt, boolean shared,
                boolean service, boolean active, int importance) {
            this(role,manual,exempt,shared,service,active,importance,false,false,Audio.IDLE);
        }

        Task(Role role, boolean manual, boolean exempt, boolean shared,boolean service,
                boolean active,int importance,boolean playbackOnly,boolean foreground,Audio audio) {
            this.role=role;
            canToggle=role!=Role.ESSENTIAL;
            autoRole=role==Role.MUSIC || role==Role.NAVIGATION;
            protectedApp=!canToggle || manual || (autoRole && !exempt);
            String policy=role==Role.ESSENTIAL ? "关键组件" :
                    !protectedApp ? null : role==Role.MUSIC ? "媒体保护" :
                    role==Role.NAVIGATION ? "导航保护" : "手动保护";
            boolean unlocked=autoRole && !protectedApp;
            boolean player=role==Role.MUSIC && unlocked;
            // 300 = IMPORTANCE_SERVICE on Android 4.x. Visible / perceptible processes stay locked.
            boolean backgroundPlayer=player && service && playbackOnly && !foreground && !active &&
                    (importance==300 || cached(importance)) && audio==Audio.IDLE;
            String runtime=shared ? "共享进程" : foreground ? "前台服务" :
                    player && audio==Audio.PLAYING ? "系统正在播放音乐" :
                    player && audio!=Audio.IDLE ? "播放状态未知" :
                    service && !backgroundPlayer ? "服务运行中" :
                    !backgroundPlayer && (active || !cached(importance)) ? "使用中" : null;
            lock=runtime!=null ? runtime : policy;
            quick=lock==null;
            followUp=unlocked && !quick;
            String state=policy!=null ? policy : autoRole ? "已解锁" : null;
            detail=backgroundPlayer && !shared ? "已解锁 · 后台媒体服务" :
                    runtime==null ? (state==null ? "空闲后台" : state) :
                    state==null ? runtime : state+" · "+runtime;
        }
    }

    static boolean ordinaryBackground(int importance, boolean shared, boolean busy,
                                      boolean system, boolean protectedRole) {
        return cached(importance) && !shared && !busy && !system && !protectedRole;
    }

    // Several vendor ROMs return only the caller, or hide the entire service list.
    static boolean reliableSnapshot(boolean self, boolean other, int serviceCount) {
        return self && other && serviceCount>0 && serviceCount<SERVICE_LIMIT;
    }

    static final int SERVICE_LIMIT=512;

    static boolean cached(int importance) {
        // Android 4.x IMPORTANCE_BACKGROUND = 400, IMPORTANCE_EMPTY = 500.
        return importance == 400 || importance == 500;
    }

    static boolean validName(String name) {
        if (name.length() < 5 || name.startsWith(".") || !name.toLowerCase(Locale.US).endsWith(".apk"))
            return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch == '/' || ch == '\\' || Character.isISOControl(ch) ||
                Character.getType(ch) == Character.FORMAT) return false;
        }
        return true;
    }

    static final class Download {
        final File file;
        final long bytes, modified;
        private Download(File file) {
            this.file = file;
            bytes = file.length();
            modified = file.lastModified();
        }

        /** root has already been resolved to a non-symlink Download on primary storage. */
        static Download inspect(File root, File candidate) throws IOException {
            if (!root.equals(candidate.getParentFile()) || !validName(candidate.getName())
                    || !candidate.isFile() || !candidate.canRead() ||
                    !candidate.equals(candidate.getCanonicalFile())) return null;
            // Reject obvious non-archive files with a misleading .apk suffix. No ZIP extraction.
            FileInputStream input = new FileInputStream(candidate);
            try {
                if (input.read()!='P' || input.read()!='K' || input.read()!=3 || input.read()!=4)
                    return null;
            } finally {
                input.close();
            }
            Download item = new Download(candidate);
            return item.bytes > 4 && item.modified > 0 ? item : null;
        }

        boolean unchanged(File root) throws IOException {
            Download now = inspect(root, file);
            return now != null && bytes == now.bytes && modified == now.modified;
        }
    }
}
