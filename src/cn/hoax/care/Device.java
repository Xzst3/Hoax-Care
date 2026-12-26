package cn.hoax.care;

import android.Manifest;
import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ActivityManager.RunningServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Debug;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.io.IOException;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Synchronous data source, called only by a worker. No polling or resident service. */
final class Device {
    static final int TASKS=0, FILES=1, APPS=2;
    private final Context context;
    private final ActivityManager am;
    private final PackageManager pm;
    private final SharedPreferences protectedApps;

    Device(Context context) {
        this.context = context.getApplicationContext();
        am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        pm = context.getPackageManager();
        protectedApps = context.getSharedPreferences("protected-apps",Context.MODE_PRIVATE);
    }

    private static String exemptionKey(String name,int uid) {
        return "exempt:"+uid+":"+name;
    }

    String toggleProtection(Entry row) {
        if (row==null || row.packageName==null || !row.canToggle) return "关键组件始终受保护";
        String name=row.packageName, exemption=exemptionKey(name,row.uid);
        // Preserve older user protections. A separate flag lets users opt out of a default.
        SharedPreferences.Editor change=protectedApps.edit().remove(name).remove(exemption);
        if (row.protectedApp && row.autoRole) change.putBoolean(exemption,true);
        else if (!row.protectedApp && !row.autoRole) change.putBoolean(name,true);
        change.apply();
        if (!row.protectedApp) return row.autoRole ? "已恢复自动保护" : "已加入保护名单";
        return row.autoRole ? "已解除保护，符合条件时可一键清理" : "已移出保护名单";
    }

    static final class Entry {
        final String title, detail, packageName, lock, management;
        final long size;
        final int uid;
        final Junk.Item junk;
        final boolean canToggle, protectedApp, autoRole, quick, followUp;
        private final boolean music;
        private final boolean task;

        // A stale list row may initiate a fresh check, never authorize a kill on its own.
        boolean canReviewTask() {
            return task && !protectedApp && (quick || followUp);
        }

        Entry(String title, String detail, String packageName, int uid, String lock, long size,
              Junk.Item junk) {
            this.title=title;
            this.detail=this.management=detail;
            this.packageName=packageName;
            this.uid=uid;
            this.lock=lock;
            this.size=size;
            this.junk=junk;
            this.canToggle=this.protectedApp=this.autoRole=this.task=this.followUp=this.music=false;
            this.quick=junk!=null && junk.quick;
        }
        private Entry(String title,ApplicationInfo app,Policy.Task rule,long pss,
                      AppVersion version,String reason) {
            this.title=title;
            packageName=app.packageName;
            uid=app.uid;
            junk=null;
            size=pss;
            task=version==null;
            canToggle=rule.canToggle;
            protectedApp=rule.protectedApp;
            autoRole=rule.autoRole;
            music=rule.role==Policy.Role.MUSIC;
            lock=task ? rule.lock : null;
            quick=task && rule.quick;
            followUp=task && rule.followUp;
            if(task){
                detail=pss>0 ? rule.detail+"    "+bytes(pss) : rule.detail;
                management=reason==null ? detail : detail+"\n"+reason;
            }else{
                String state=protectedApp || autoRole ? rule.detail : "普通应用";
                detail=state+"  ·  "+version.label;
                management=version.detail+"\n"+(reason==null ? state : reason);
            }
        }
    }

    static final class Page {
        long ramFree, ramTotal, diskFree, diskTotal;
        String error, warning, careVersion;
        final ArrayList<Entry> rows = new ArrayList<Entry>();
    }

    Page scan(int tab) { return scan(tab,false); }

    Page scan(int tab,boolean quick) {
        Page result = new Page();
        try {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            result.ramFree = info.availMem;
            result.ramTotal = info.totalMem;
        } catch (RuntimeException ignored) {}
        try {
            String state = Environment.getExternalStorageState();
            if (Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                StatFs stats = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath());
                result.diskFree = stats.getAvailableBytes();
                result.diskTotal = stats.getTotalBytes();
            }
        } catch (RuntimeException ignored) {}
        try {
            if (tab == FILES) files(result,quick);
            else if (tab == APPS) applications(result);
            else tasks(result,!quick);
        } catch (RuntimeException ex) {
            result.rows.clear();
            result.error = "系统暂时无法提供列表，请刷新重试";
        }
        return result;
    }

    private File storage() throws IOException {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState()) ||
            context.checkCallingOrSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED) return null;
        return Environment.getExternalStorageDirectory().getCanonicalFile();
    }

    private static boolean reliable(List<RunningAppProcessInfo> processes,List<RunningServiceInfo> services) {
        if (processes==null || services==null) return false;
        boolean self=false,other=false;
        int uid=android.os.Process.myUid();
        for (RunningAppProcessInfo process : processes) {
            if (process==null) return false;
            if (process.uid==uid) self=true;
            else other=true;
        }
        return Policy.reliableSnapshot(self,other,services.size());
    }

    // A cache directory is eligible only when its owner can be identified unambiguously.
    private Set<String> cachePackages(Page page) {
        try {
            List<RunningAppProcessInfo> processes=am.getRunningAppProcesses();
            List<RunningServiceInfo> services=am.getRunningServices(Policy.SERVICE_LIMIT);
            if (reliable(processes,services)) {
                Set<Integer> active=new HashSet<Integer>();
                for (RunningServiceInfo service : services) active.add(service.uid);
                for (RunningAppProcessInfo process : processes)
                    if (!Policy.cached(process.importance) || process.pkgList==null ||
                            process.pkgList.length!=1) active.add(process.uid);
                return idleCacheOwners(active);
            }
        } catch (RuntimeException unavailable) {
            // Manufacturer restrictions on process information must not affect public folders.
        }
        if (page!=null) page.warning="已跳过无法核对的应用缓存";
        return Collections.emptySet();
    }

    private Set<String> idleCacheOwners(Set<Integer> active) {
        Set<String> allowed=new HashSet<String>();
        Roles roles=new Roles();
        for (ApplicationInfo app : pm.getInstalledApplications(0)) {
            if (Thread.currentThread().isInterrupted()) break;
            String name=app.packageName;
            if (system(app) || active.contains(app.uid) || context.getPackageName().equals(name)) continue;
            Policy.Task rule=roles.rule(app,label(app),false,false,false,400);
            if (rule.protectedApp || rule.autoRole) continue;
            String[] packages=pm.getPackagesForUid(app.uid);
            if (packages!=null && packages.length==1 && packages[0].equals(name)) allowed.add(name);
        }
        return allowed;
    }

    private String archiveLabel(File file) {
        try {
            android.content.pm.PackageInfo apk=pm.getPackageArchiveInfo(file.getAbsolutePath(),0);
            if (apk==null || apk.packageName==null) return "安装包 · 未识别";
            int installed=pm.getPackageInfo(apk.packageName,0).versionCode;
            return installed>apk.versionCode ? "旧版安装包" :
                    installed==apk.versionCode ? "同版已安装" : "新版安装包";
        } catch (PackageManager.NameNotFoundException missing) { return "安装包 · 未安装"; }
          catch (RuntimeException unreadable) { return "安装包"; }
    }

    private void files(Page result,boolean quick) {
        try {
            File root=storage();
            if (root==null) {
                result.error="请检查主存储是否可用，以及应用的存储权限";
                return;
            }
            Junk.Result scan=Junk.scan(root,cachePackages(result),System.currentTimeMillis());
            if (scan.limited) result.warning="已达扫描上限";
            else if (scan.inaccessible) result.warning="部分目录无法访问";
            SimpleDateFormat date=new SimpleDateFormat("yyyy/MM/dd",Locale.US);
            int archives=0;
            for (Junk.Item item : scan.items) {
                if (Thread.currentThread().isInterrupted()) return;
                String kind=!quick && item.kind==Junk.Kind.APK && archives++<40 ?
                        archiveLabel(item.file) : item.kind.title;
                String detail=bytes(item.bytes)+"  ·  "+kind+"  ·  "+date.format(new Date(item.modified));
                result.rows.add(new Entry(item.file.getName(),detail,null,0,null,item.bytes,item));
            }
            Collections.sort(result.rows,new Comparator<Entry>() {
                public int compare(Entry a,Entry b) {
                    if (a.quick!=b.quick) return a.quick ? -1 : 1;
                    return bySize(a,b);
                }
            });
        } catch (IOException ex) { result.error="主存储暂时不可用"; }
    }

    interface Progress { void update(String phase,int done,int total); }
    static final class Removed {
        int count;
        long bytes;
    }

    Removed removeFiles(List<Entry> files,boolean quick,Progress progress) {
        Removed removed=new Removed();
        if (files.isEmpty()) return removed;
        try {
            File root=storage();
            if (root==null) return removed;
            Set<String> packages=cachePackages(null);
            int done=0;
            for (Entry row : files) {
                if (Thread.currentThread().isInterrupted()) break;
                try {
                    if (row.junk!=null && row.junk.remove(root,packages,System.currentTimeMillis(),quick)) {
                        removed.count++;
                        removed.bytes+=row.junk.bytes;
                    }
                } catch (IOException ignored) {}
                  catch (SecurityException ignored) {}
                done++;
                if (done%20==0 || done==files.size()) progress.update("正在清理文件",done,files.size());
            }
        } catch (IOException ignored) {}
          catch (RuntimeException ignored) {}
        return removed;
    }

    private String label(ApplicationInfo app) {
        String text = String.valueOf(app.loadLabel(pm)).replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
        if (text.length() == 0) return "未命名应用";
        return text.length() > 128 ? text.substring(0,128) : text;
    }

    private static boolean system(ApplicationInfo app) {
        return (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP |
                ApplicationInfo.FLAG_PERSISTENT)) != 0 || app.uid % 100000 < 10000;
    }

    private void applications(Page page) {
        final Collator byName = Collator.getInstance(Locale.CHINA);
        Roles roles=new Roles();
        // Obtain versions in one worker query, without a per-row Binder call.
        for (PackageInfo pkg : pm.getInstalledPackages(0)) {
            if (Thread.currentThread().isInterrupted()) return;
            ApplicationInfo app=pkg==null ? null : pkg.applicationInfo;
            if (app==null || app.packageName==null) continue;
            if (context.getPackageName().equals(app.packageName)) {
                page.careVersion=new AppVersion(pkg.versionName,pkg.versionCode).detail;
                continue;
            }
            if (system(app)) continue;
            String title=label(app);
            Policy.Task rule=roles.rule(app,title,false,false,false,400);
            AppVersion version=new AppVersion(pkg.versionName,pkg.versionCode);
            page.rows.add(new Entry(title,app,rule,0,version,roles.reason(app.packageName,rule)));
        }
        Collections.sort(page.rows,new Comparator<Entry>() {
            public int compare(Entry a, Entry b) { return byName.compare(a.title,b.title); }
        });
    }

    private static final class Group {
        int importance = Integer.MAX_VALUE;
        int uid=-1;
        boolean shared, active;
        final Set<Integer> pids=new HashSet<Integer>();
        long pss;
    }

    private Policy.Audio audioState() {
        try {
            AudioManager audio=(AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            if (audio!=null) return audio.isMusicActive() ? Policy.Audio.PLAYING : Policy.Audio.IDLE;
        } catch (RuntimeException unavailable) {}
        return Policy.Audio.UNKNOWN;
    }

    private static final class Services {
        boolean foreground, playbackOnly=true;
        final HashSet<Integer> pids=new HashSet<Integer>();
        String owner;

        void add(RunningServiceInfo service) {
            if (service.service==null) playbackOnly=false;
            else {
                String name=service.service.getPackageName();
                if (owner!=null && !owner.equals(name)) playbackOnly=false;
                owner=name;
                if (!Policy.musicService(name,service.service.getClassName())) playbackOnly=false;
            }
            foreground |= service.foreground || (service.flags & RunningServiceInfo.FLAG_FOREGROUND)!=0;
            if (service.pid<=0 || service.restarting!=0 || service.clientCount>0 ||
                (service.flags & (RunningServiceInfo.FLAG_SYSTEM_PROCESS |
                    RunningServiceInfo.FLAG_PERSISTENT_PROCESS))!=0) playbackOnly=false;
            pids.add(service.pid);
        }
    }

    private void protectHandlers(Set<String> names, Intent role) {
        List<ResolveInfo> handlers = pm.queryIntentActivities(role,0);
        if (handlers != null) for (ResolveInfo info : handlers) {
            if (info.activityInfo != null) names.add(info.activityInfo.packageName);
        }
    }

    private final class Roles {
        final Set<String> homes=new HashSet<String>(), music=new HashSet<String>(),
                navigation=new HashSet<String>();
        final Map<String,String> services=new HashMap<String,String>();
        Roles() {
            protectHandlers(homes,new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
            service("android.view.InputMethod","输入法");
            service("android.net.VpnService","VPN 服务");
            service("android.accessibilityservice.AccessibilityService","无障碍服务");
            protectHandlers(music,new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC));
            protectHandlers(music,new Intent(Intent.ACTION_VIEW).setDataAndType(
                    Uri.parse("file:///storage/sample.mp3"),"audio/mpeg"));
            protectHandlers(navigation,new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS));
            protectHandlers(navigation,new Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0")));
        }

        private void service(String action,String role) {
            List<ResolveInfo> handlers=pm.queryIntentServices(new Intent(action),0);
            if (handlers!=null) for (ResolveInfo info : handlers)
                if (info.serviceInfo!=null) services.put(info.serviceInfo.packageName,role);
        }

        String reason(String pkg,Policy.Task rule) {
            if (rule.canToggle) return null;
            if (homes.contains(pkg)) return "可用作系统桌面，已自动保护。";
            String service=services.get(pkg);
            if (service!=null) return "应用声明了"+service+"，即使未启用也会受到保护。";
            return "应用名称或包名符合车机及系统组件保护规则。";
        }

        Policy.Task rule(ApplicationInfo app,String title,boolean shared,boolean service,
                         boolean active,int importance) {
            return rule(app,title,shared,service,active,importance,false,false,Policy.Audio.IDLE);
        }

        Policy.Task rule(ApplicationInfo app,String title,boolean shared,boolean service,
                         boolean active,int importance,boolean playbackOnly,
                         boolean foreground,Policy.Audio audio) {
            String name=app.packageName;
            Policy.Role role=Policy.role(name+" "+title,homes.contains(name)||services.containsKey(name),music.contains(name),
                    navigation.contains(name));
            return new Policy.Task(role,protectedApps.getBoolean(name,false),
                    protectedApps.getBoolean(exemptionKey(name,app.uid),false),shared,service,active,importance,
                    playbackOnly,foreground,audio);
        }
    }

    private void tasks(Page page, boolean measure) {
        tasks(page,measure,null);
    }

    private void tasks(Page page, boolean measure, String filter) {
        boolean permitted=context.checkCallingOrSelfPermission(Manifest.permission.KILL_BACKGROUND_PROCESSES)
                ==PackageManager.PERMISSION_GRANTED;
        Roles roles=new Roles();
        List<RunningAppProcessInfo> processes = am.getRunningAppProcesses();
        List<RunningServiceInfo> services=null;
        try { services=am.getRunningServices(Policy.SERVICE_LIMIT); } catch (RuntimeException inaccessible) {}
        if (processes == null || processes.isEmpty()) {
            page.error = "无法核对运行状态，已暂停任务管理";
            return;
        }
        boolean restricted=!permitted || !reliable(processes,services);
        if (restricted) page.warning="系统限制任务管理，仅可查看";
        if (services==null) services=Collections.emptyList();
        Set<Integer> unknown = new HashSet<Integer>();
        Map<Integer,Services> busy=new HashMap<Integer,Services>();
        Map<String,Integer> serving=new HashMap<String,Integer>();
        for (RunningServiceInfo service : services) {
            Services summary=busy.get(service.uid);
            if (summary==null) { summary=new Services(); busy.put(service.uid,summary); }
            summary.add(service);
            if (service.service!=null) serving.put(service.service.getPackageName(),service.uid);
        }
        Map<String,Group> groups = new HashMap<String,Group>();
        ArrayList<RunningAppProcessInfo> measured = new ArrayList<RunningAppProcessInfo>();
        for (RunningAppProcessInfo p : processes) {
            if (p.pkgList == null || p.pkgList.length == 0) {
                unknown.add(p.uid);
                continue;
            }
            for (String name : p.pkgList) {
                if (name == null || name.equals(context.getPackageName())) continue;
                if (filter!=null && !filter.equals(name)) continue;
                Group group = groups.get(name);
                if (group == null) { group = new Group(); groups.put(name,group); }
                if (group.uid!=-1 && group.uid!=p.uid) group.shared=true;
                group.uid=p.uid;
                group.pids.add(p.pid);
                group.importance = Math.min(group.importance,p.importance);
                Services handlers=busy.get(p.uid);
                boolean backgroundService=p.importance==RunningAppProcessInfo.IMPORTANCE_SERVICE &&
                        handlers!=null && handlers.pids.contains(p.pid);
                group.active |= !Policy.cached(p.importance) && !backgroundService;
                group.shared |= p.pkgList.length != 1;
                if (measure && p.pkgList.length == 1 && p.uid % 100000 >= 10000)
                    measured.add(p);
            }
        }
        // Some ROMs omit the package list for service-only processes. Offer details, never a kill.
        for (Map.Entry<String,Integer> owner : serving.entrySet()) {
            String name=owner.getKey();
            if ((filter!=null && !filter.equals(name)) || groups.containsKey(name) ||
                    !protectedApps.getBoolean(exemptionKey(name,owner.getValue()),false)) continue;
            Group group=new Group();
            group.uid=owner.getValue();
            group.active=true;
            groups.put(name,group);
        }
        if (measure && !measured.isEmpty()) {
            int[] ids = new int[measured.size()];
            for (int i=0; i<ids.length; i++) ids[i] = measured.get(i).pid;
            try {
                Debug.MemoryInfo[] samples = am.getProcessMemoryInfo(ids);
                if (samples != null) for (int i=0; i<Math.min(samples.length,ids.length); i++) {
                    if (samples[i] != null)
                        groups.get(measured.get(i).pkgList[0]).pss += 1024L*samples[i].getTotalPss();
                }
            } catch (RuntimeException ignored) {}
        }
        Policy.Audio audio=audioState();
        for (Map.Entry<String,Group> item : groups.entrySet()) {
            if (Thread.currentThread().isInterrupted()) return;
            String name = item.getKey();
            Group group = item.getValue();
            try {
                ApplicationInfo app = pm.getApplicationInfo(name,0);
                if (system(app) || context.getPackageName().equals(name)) continue;
                boolean launchable=pm.getLaunchIntentForPackage(name)!=null;
                if (!launchable && !protectedApps.getBoolean(exemptionKey(name,app.uid),false)) continue;
                String title = label(app);
                String[] uidNames = pm.getPackagesForUid(app.uid);
                boolean shared = group.shared || group.uid!=app.uid || uidNames == null || uidNames.length!=1 ||
                                 !name.equals(uidNames[0]);
                Services summary=busy.get(app.uid);
                boolean service=summary!=null || serving.containsKey(name);
                boolean player=summary!=null && summary.playbackOnly && name.equals(summary.owner) &&
                        Integer.valueOf(app.uid).equals(serving.get(name)) &&
                        group.pids.containsAll(summary.pids);
                Policy.Task rule=roles.rule(app,title,shared,service,
                        restricted || !launchable || group.active || unknown.contains(app.uid),
                        group.importance,player,summary!=null && summary.foreground,audio);
                page.rows.add(new Entry(title,app,rule,group.pss,null,roles.reason(name,rule)));
            } catch (PackageManager.NameNotFoundException removed) {}
        }
        Collections.sort(page.rows,new Comparator<Entry>() {
            public int compare(Entry a, Entry b) {
                if ((a.lock==null)!=(b.lock==null)) return a.lock==null ? -1 : 1;
                return bySize(a,b);
            }
        });
    }

    static final class TaskResult {
        // requested is independent. The four outcome counts partition the candidate list.
        int requested, ended, remaining, unknown, skipped;
        // A subset of remaining, counted once per package even if several services restart.
        final Set<String> restarting=new HashSet<String>();
        final ArrayList<Entry> followUp=new ArrayList<Entry>();

        void record(Entry row,Policy.Outcome outcome,boolean restartPending) {
            switch (outcome) {
                case ENDED: ended++; return;
                case SKIPPED: skipped++; return;
                case UNKNOWN: unknown++; break;
                case REMAINING:
                    remaining++;
                    if (restartPending) restarting.add(row.packageName);
                    break;
            }
            if (!row.canToggle || row.protectedApp) return;
            if ("com.maxmpz.audioplayer".equals(row.packageName)) followUp.add(0,row);
            else followUp.add(row);
        }
    }

    /** Recheck raw process and service lists. A hidden launcher icon or lost package name alone
     *  is not evidence that a process has stopped. A restarting service also counts as present. */
    private static final class Presence {
        final Set<Integer> uids=new HashSet<Integer>();
        final Set<String> packages=new HashSet<String>();
        final Set<String> restarting=new HashSet<String>();
        boolean reliable;

        boolean seen(Entry row) {
            return uids.contains(row.uid) || packages.contains(row.packageName);
        }
    }

    private Presence observe() {
        Presence result=new Presence();
        if (Thread.currentThread().isInterrupted()) return result;
        try {
            List<RunningAppProcessInfo> processes=am.getRunningAppProcesses();
            if (processes!=null) for (RunningAppProcessInfo p : processes) {
                result.uids.add(p.uid);
                if (p.pkgList!=null) Collections.addAll(result.packages,p.pkgList);
            }
            List<RunningServiceInfo> services=am.getRunningServices(Policy.SERVICE_LIMIT);
            if (services!=null) for (RunningServiceInfo s : services) {
                result.uids.add(s.uid);
                if (s.service!=null) {
                    String name=s.service.getPackageName();
                    result.packages.add(name);
                    // A queued restart can have no PID. Attribute it to its component, not a shared UID.
                    if (s.restarting!=0) result.restarting.add(name);
                }
            }
            result.reliable=reliable(processes,services);
        } catch (RuntimeException unavailable) {
            // Positive observations still count, but missing entries remain unconfirmed.
        }
        return result;
    }

    TaskResult applyTasks(List<Entry> approved) {
        TaskResult result=new TaskResult();
        Set<String> visited=new HashSet<String>(), sent=new HashSet<String>();
        ArrayList<Entry> review=new ArrayList<Entry>();
        for (Entry item : approved) {
            if (!item.task || !visited.add(item.packageName)) continue;
            if (!item.canReviewTask()) {
                result.skipped++;
                continue;
            }
            if (Thread.currentThread().isInterrupted()) { result.unknown++; continue; }
            Entry candidate=item;
            try {
                // Always re-evaluate protection, service owners and process importance before a request.
                Page current=new Page();
                tasks(current,false,item.packageName);
                if (current.error==null && current.rows.size()==1) {
                    candidate=current.rows.get(0);
                    if (candidate.uid!=item.uid || !candidate.packageName.equals(item.packageName) ||
                            !candidate.title.equals(item.title) || candidate.protectedApp) {
                        result.skipped++;
                        continue;
                    }
                    // Only the new snapshot can tell whether playback has started or stopped.
                    if (candidate.quick && candidate.lock==null
                            && (!candidate.music || audioState()==Policy.Audio.IDLE)
                            && !Thread.currentThread().isInterrupted()) {
                        am.killBackgroundProcesses(candidate.packageName);
                        sent.add(candidate.packageName);
                        result.requested++;
                    }
                }
            } catch (RuntimeException ignored) {
                // OEM restrictions must never be reported as a completed cleanup.
            }
            review.add(candidate);
        }
        if (review.isEmpty()) return result;
        if (!sent.isEmpty()) {
            // One grace period per batch on the worker. Android may defer or restart a service.
            try { Thread.sleep(450); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        Presence after=observe();
        for (Entry row : review) {
            result.record(row,Policy.outcome(sent.contains(row.packageName),after.seen(row),after.reliable),
                    after.restarting.contains(row.packageName));
        }
        return result;
    }

    // Long.compare is API 19. Keep the comparator usable on Jelly Bean 4.3.
    private static int bySize(Entry a, Entry b) {
        return a.size == b.size ? 0 : (a.size > b.size ? -1 : 1);
    }

    static String bytes(long value) {
        if (value < 1024) return value + " B";
        if (value < 1024L*1024) return Math.round(value/1024.0)+" KB";
        if (value < 1024L*1024*1024) return Math.round(value/1048576.0)+" MB";
        return String.format(Locale.US,"%.1f GB",value/1073741824.0);
    }
}
