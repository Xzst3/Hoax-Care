package cn.hoax.care;

/** Local JVM tests. Never contacts Android or starts/stops processes. */
public final class TaskChecks {
    private static int checks;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("task check " + (checks+1));
        checks++;
    }

    public static void main(String[] args) {
        check(Policy.role("com.maxmpz.audioplayer Poweramp",false,false,false)==Policy.Role.MUSIC);
        check(Policy.role("com.maxmpz.audioplayer Poweramp 车机版",false,false,false)==Policy.Role.MUSIC);
        check(Policy.role("com.maxmpz.audioplayer Poweramp 车机版",true,false,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("com.maxmpz.audioplayer.launcher 车机",false,false,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("unknown",false,true,false)==Policy.Role.MUSIC);
        check(Policy.role("unknown",false,false,true)==Policy.Role.NAVIGATION);
        check(Policy.role("com.autonavi 高德地图",false,false,false)==Policy.Role.NAVIGATION);
        check(Policy.role("Poweramp",true,true,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("安吉星",false,true,true)==Policy.Role.ESSENTIAL);
        check(Policy.role("Hoax 桌面",false,true,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("com.sample.notes",false,false,false)==Policy.Role.NORMAL);
        check(Policy.reliableSnapshot(true,true,1));
        check(Policy.reliableSnapshot(true,true,Policy.SERVICE_LIMIT-1));
        check(!Policy.reliableSnapshot(true,false,1));
        check(!Policy.reliableSnapshot(false,true,2));
        check(!Policy.reliableSnapshot(true,true,0));
        check(!Policy.reliableSnapshot(true,true,Policy.SERVICE_LIMIT));
        String companion="cn.hoax.tv Hoax 播放页";
        Policy.Role display=Policy.role(companion,false,false,false);
        check(display==Policy.Role.NORMAL);
        check(Policy.role(companion,true,false,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("io.github.ybshayu.ns NiSA桌面",true,false,false)==Policy.Role.ESSENTIAL);
        check(Policy.role("org.example.files 文件管理器",true,true,false)==Policy.Role.ESSENTIAL);
        for (String es:new String[]{"com.estrongs.android.pop ES文件浏览器",
                "com.estrongs.android.pop.tv ES文件管理器", "com.estrongs.android.pop.pro ES File Explorer",
                "com.estrongs.android.pop_pro ES File Explorer Pro"}) {
            Policy.Role fileRole=Policy.role(es,false,true,false);
            check(fileRole==Policy.Role.NORMAL);
            check(Policy.role(es,true,true,false)==Policy.Role.ESSENTIAL);
            check(!new Policy.Task(fileRole,true,false,false,false,false,400).quick);
            check(!new Policy.Task(fileRole,false,false,false,true,false,300).quick);
            check(!new Policy.Task(fileRole,false,false,false,false,true,100).quick);
        }
        check(Policy.role("com.estrongs.android.music ES播放器",false,true,false)==Policy.Role.MUSIC);
        check(Policy.role("cn.hoax.notes Hoax Notes",false,false,false)==Policy.Role.NORMAL);
        check(Policy.role("cn.hoax.music Hoax Music",false,true,false)==Policy.Role.MUSIC);
        Policy.Task companionIdle=new Policy.Task(display,false,false,false,false,false,400);
        check(companionIdle.canToggle && companionIdle.quick && !companionIdle.protectedApp);
        check(!new Policy.Task(display,false,false,false,false,true,100).quick);
        check(!new Policy.Task(display,true,false,false,false,false,400).quick);
        AppVersion version=new AppVersion("1.0.8",9);
        check(version.label.equals("版本 1.0.8") && version.detail.contains("构建号 9"));
        check(new AppVersion(null,39).detail.equals("构建号 39"));
        check(new AppVersion(" \t\n ",0).label.equals("构建号 0"));
        check(new AppVersion("v2\nBeta\u202e",5).label.equals("版本 v2 Beta"));
        check(new AppVersion("1.0.0-preview-123456789-extended-test",12345678).detail.endsWith("构建号 12345678"));
        for (Policy.Role role : new Policy.Role[]{Policy.Role.MUSIC,Policy.Role.NAVIGATION}) {
            Policy.Task idle=new Policy.Task(role,false,false,false,false,false,400);
            check(idle.protectedApp && idle.autoRole && idle.canToggle);
            check(!idle.quick && idle.lock!=null);
            Policy.Task unlocked=new Policy.Task(role,false,true,false,false,false,400);
            check(!unlocked.protectedApp && unlocked.lock==null && unlocked.canToggle);
            check(unlocked.quick && !unlocked.followUp && unlocked.detail.contains("已解锁"));
            Policy.Task service=new Policy.Task(role,false,true,false,true,false,400);
            check(service.canToggle && !service.protectedApp && !service.quick && service.lock!=null);
            check(service.followUp);
            check(service.detail.contains("服务") && service.detail.contains("已解锁"));
            Policy.Task restored=new Policy.Task(role,true,true,false,false,false,400);
            check(restored.lock!=null && restored.protectedApp && !restored.quick);
        }
        for (Policy.Role role : Policy.Role.values()) {
            for (int flags=0;flags<32;flags++) {
                boolean manual=(flags&1)!=0, exempt=(flags&2)!=0, shared=(flags&4)!=0;
                boolean service=(flags&8)!=0, active=(flags&16)!=0;
                for (int importance : new int[]{0,100,125,130,200,300,350,400,500,501}) {
                    Policy.Task row=new Policy.Task(role,manual,exempt,shared,service,active,importance);
                    boolean safe=(importance==400 || importance==500) && !shared && !service && !active;
                    boolean optedIn=(role==Policy.Role.MUSIC || role==Policy.Role.NAVIGATION)
                            && exempt && !manual;
                    boolean allowed=safe && (optedIn || (role==Policy.Role.NORMAL && !manual));
                    check(row.quick==allowed);
                    check((row.lock==null)==allowed);
                    check(row.followUp==(optedIn && !allowed));
                    check(row.canToggle==(role!=Policy.Role.ESSENTIAL));
                }
            }
        }
        String poweramp="com.maxmpz.audioplayer";
        String headset=poweramp+".player.HeadsetMicroService";
        check(Policy.musicService(poweramp,poweramp+".player.PlayerService"));
        check(Policy.musicService(poweramp,headset));
        check(!Policy.musicService(poweramp+".other",headset));
        check(!Policy.musicService("com.example","com.example.HeadsetMicroService"));
        check(!Policy.musicService(poweramp,poweramp+".HeadsetMicroService"));
        check(Policy.musicService("com.example","com.example.MusicPlaybackService"));
        check(!Policy.musicService(poweramp,poweramp+".player.ScannerService"));
        check(!Policy.musicService("com.example","com.example.DownloadService"));
        check(!Policy.musicService("com.example","com.example.VideoPlayerService"));
        check(!Policy.musicService(poweramp,null));
        for (Policy.Role role : Policy.Role.values()) {
            for (Policy.Audio audio : Policy.Audio.values()) {
                for (int importance : new int[]{0,100,130,200,230,300,350,400,500,501}) {
                    for (int flags=0;flags<64;flags++) {
                        boolean manual=(flags&1)!=0, exempt=(flags&2)!=0, shared=(flags&4)!=0;
                        boolean playbackOnly=(flags&8)!=0, foreground=(flags&16)!=0, active=(flags&32)!=0;
                        Policy.Task row=new Policy.Task(role,manual,exempt,shared,true,active,
                                importance,playbackOnly,foreground,audio);
                        boolean unlocked=(role==Policy.Role.MUSIC || role==Policy.Role.NAVIGATION)
                                && exempt && !manual;
                        boolean allowed=role==Policy.Role.MUSIC && unlocked && !shared && playbackOnly
                                && !foreground && !active && audio==Policy.Audio.IDLE &&
                                (importance==300 || importance==400 || importance==500);
                        check(row.quick==allowed && (row.lock==null)==allowed);
                        check(row.followUp==(unlocked && !allowed));
                    }
                }
            }
        }
        for (Policy.Audio audio : new Policy.Audio[]{Policy.Audio.PLAYING,Policy.Audio.UNKNOWN}) {
            Policy.Task paused=new Policy.Task(Policy.Role.MUSIC,false,true,false,false,false,
                    400,false,false,audio);
            check(!paused.quick && paused.followUp && paused.lock!=null);
        }
        check(Policy.outcome(true,false,true)==Policy.Outcome.ENDED);
        check(Policy.outcome(false,false,true)==Policy.Outcome.SKIPPED);
        for (boolean requested : new boolean[]{false,true}) {
            check(Policy.outcome(requested,false,false)==Policy.Outcome.UNKNOWN);
            check(Policy.outcome(requested,true,false)==Policy.Outcome.REMAINING);
            check(Policy.outcome(requested,true,true)==Policy.Outcome.REMAINING);
        }
        System.out.println(checks+" task checks passed");
    }
}
