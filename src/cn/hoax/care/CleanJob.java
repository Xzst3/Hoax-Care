package cn.hoax.care;

import android.os.AsyncTask;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/** One user-initiated operation, retained across a configuration change. */
final class CleanJob extends AsyncTask<Void,CleanJob.Step,CleanJob.Report> implements Device.Progress {
    static final int QUICK=-1, SWIPE=-2;
    private final Device device;
    private final int page;
    private final List<Device.Entry> approved;
    private final Handler ui=new Handler();
    private CleanOverlay overlay;
    private boolean scanning;
    private Step step;
    private Step pending;
    private Report report;
    private long phaseStart;

    CleanJob(Device device,int page,List<Device.Entry> approved) {
        this.device=device;
        this.page=page;
        this.approved=approved;
        scanning=page==QUICK;
        step=new Step(scanning ? "查找过期缓存和可回收后台" :
                page==Device.FILES ? "核对文件路径、时间和大小" : "核对应用和运行状态",0,0);
        phaseStart=SystemClock.uptimeMillis();
    }

    void attach(CleanOverlay view) {
        ui.removeCallbacks(dismissSwipe);
        overlay=view;
        if (view!=null) {
            showPhase();
            if (report!=null) present();
        }
    }

    List<Device.Entry> followUp() {
        return report==null ? java.util.Collections.<Device.Entry>emptyList() : report.followUp;
    }

    private final Runnable dismissSwipe=new Runnable() {
        @Override public void run() {
            if (overlay!=null && overlay.isResult()) overlay.dismiss();
        }
    };

    private void present() {
        overlay.finish(report.ok,report.title,report.message,!report.followUp.isEmpty());
        if (page==SWIPE && report.ok) ui.postDelayed(dismissSwipe,870);
    }

    private void showPhase() {
        if (overlay==null) return;
        overlay.start(scanning,scanning ? "正在扫描" : "正在清理",step.message);
        overlay.update(step.message,step.done,step.total);
    }

    static final class Step {
        final String message;
        final int done,total;
        Step(String message,int done,int total) {
            this.message=message;
            this.done=done;
            this.total=total;
        }
    }

    static final class Report {
        final boolean ok;
        final String title,message;
        final List<Device.Entry> followUp;
        Report(boolean ok,String title,String message) {
            this(ok,title,message,java.util.Collections.<Device.Entry>emptyList());
        }
        Report(boolean ok,String title,String message,List<Device.Entry> followUp) {
            this.followUp=followUp;
            this.ok=ok;
            this.title=title;
            this.message=message;
        }
    }

    @Override public void update(String message,int done,int total) {
        publishProgress(new Step(message,done,total));
    }

    @Override protected void onProgressUpdate(Step... progress) {
        if (scanning) {
            boolean queued=pending!=null;
            pending=progress[0];
            if (queued) return;
            phaseStart=Math.max(phaseStart+480,SystemClock.uptimeMillis());
            ui.postAtTime(new Runnable() {
                @Override public void run() {
                    scanning=false;
                    step=pending;
                    pending=null;
                    showPhase();
                }
            },phaseStart);
        } else {
            step=progress[0];
            if (overlay!=null) overlay.update(step.message,step.done,step.total);
        }
    }

    @Override protected Report doInBackground(Void... params) {
        try {
            return perform();
        } catch (RuntimeException ex) {
            return new Report(false,"清理中断","系统未完成全部操作，请刷新列表查看现状。");
        }
    }

    private Report perform() {
        boolean quick=page==QUICK;
        List<Device.Entry> files=new ArrayList<Device.Entry>(), tasks=new ArrayList<Device.Entry>();
        int manual=0;
        String warning="";
        if (quick) {
            Device.Page storage=device.scan(Device.FILES,true);
            if (storage.error!=null) warning+="\n"+storage.error;
            else if (storage.warning!=null) warning+="\n"+storage.warning;
            for (Device.Entry row : storage.rows) {
                if (row.quick) files.add(row);
                else manual++;
            }
            Device.Page idle=device.scan(Device.TASKS,true);
            if (idle.error!=null) warning+="\n"+idle.error;
            else if (idle.warning!=null) warning+="\n"+idle.warning;
            for (Device.Entry row : idle.rows) if (row.quick || row.followUp) tasks.add(row);
        } else if (page==Device.FILES) files.addAll(approved);
        else if (page==Device.TASKS || page==SWIPE) tasks.addAll(approved);
        if (files.isEmpty() && tasks.isEmpty()) {
            String message="没有符合条件的旧缓存和可回收后台。";
            if (manual>0) message+="\n另有 "+manual+" 个文件，可在「垃圾扫描」里查看。";
            return new Report(warning.isEmpty(),warning.isEmpty()?"无需清理":"扫描未完成",
                    (warning.isEmpty()?message:"没有执行清理。")+warning);
        }
        if (!files.isEmpty()) update("正在清理文件",0,files.size());
        Device.Removed removed=device.removeFiles(files,quick,this);
        Device.TaskResult checked=null;
        if (!tasks.isEmpty()) {
            update("正在清理并复查后台",0,0);
            checked=device.applyTasks(tasks);
        }
        int skipped=files.size()-removed.count;
        int completed=removed.count;
        StringBuilder result=new StringBuilder();
        List<Device.Entry> followUp=java.util.Collections.emptyList();
        if (!files.isEmpty()) line(result,"已删除 "+removed.count+" 个文件 · "+Device.bytes(removed.bytes));
        if (checked!=null) {
            completed+=checked.ended;
            skipped+=checked.skipped;
            followUp=checked.followUp;
            int restarting=checked.restarting.size();
            if (page==SWIPE && tasks.size()==1 && restarting==1) {
                String title=tasks.get(0).title;
                String text=checked.requested>0 ? "已请求回收 "+title+"，仍有服务等待重启。"
                        : title+" 的后台服务正在等待重启。";
                if (!followUp.isEmpty()) text+="\n如需停止，请进入「系统详情」点「强行停止」。";
                return new Report(false,"系统已安排服务重启",text,followUp);
            }
            if (checked.requested>0)
                line(result,"请求回收 "+checked.requested+" 个应用"+
                        (checked.ended==0?"":"，复查时 "+checked.ended+" 个已停止"));
            if (restarting>0) {
                String who=restarting+" 个应用";
                for (Device.Entry item : followUp) {
                    if (!checked.restarting.contains(item.packageName)) continue;
                    who=item.title+(restarting>1?" 等 "+restarting+" 个应用":"");
                    break;
                }
                line(result,"系统已安排 "+who+" 的服务重启");
            }
            int running=checked.remaining-restarting;
            if (running>0) line(result,"仍在运行 "+running+" 个应用");
            if (checked.unknown>0) line(result,"无法确认 "+checked.unknown+" 个应用的状态");
            if (!followUp.isEmpty()) {
                for (Device.Entry first : followUp) {
                    if (checked.restarting.contains(first.packageName)) continue;
                    String reason=first.lock==null?"":(" · "+first.lock);
                    int others=followUp.size()-restarting;
                    line(result,first.title+(others>1?" 等 "+others+" 个应用":"")+reason);
                    break;
                }
                line(result,"如需停止，可进入系统详情点「强行停止」。");
            }
        }
        if (skipped>0) line(result,"状态变化或权限受限，跳过 "+skipped+" 项");
        if (manual>0) line(result,"保留 "+manual+" 个待确认文件");
        boolean ok=skipped==0 && warning.isEmpty() && (checked==null ||
                (checked.remaining==0 && checked.unknown==0 && followUp.isEmpty()));
        String heading=ok?"清理完成":completed>0?"部分完成":!followUp.isEmpty()?"需要手动处理":"未能确认清理";
        if (page==SWIPE && ok) heading="复查时未见运行";
        return new Report(ok,heading,result.toString()+warning,followUp);
    }

    private static void line(StringBuilder message,String text) {
        if (message.length()>0) message.append('\n');
        message.append(text);
    }

    @Override protected void onPostExecute(final Report result) {
        // Keep very fast operations legible without delaying the actual work or blocking the UI.
        long delay=Math.max(0,phaseStart+(page==SWIPE?260:scanning && pending==null?600:720)-SystemClock.uptimeMillis());
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                report=result;
                if (overlay!=null) present();
            }
        },delay);
    }
}
