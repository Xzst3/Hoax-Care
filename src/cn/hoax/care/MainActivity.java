package cn.hoax.care;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Manual selections are reviewed separately from the narrow quick-clean policy. */
public final class MainActivity extends Activity {
    static final int PRIMARY=0xFF3659DF;
    private static final int INK=0xFF16243D, GRAY=0xFF56657E, PALE=0xFFE9EFFC, WHITE=Color.WHITE;
    private static final int RED=0xFFBE374A, MATCH=-1, AUTO=-2;
    private static final String[] TABS={"后台任务","垃圾扫描","应用管理"};
    private int tab, screenW, screenH, inset;
    private boolean compact, sideBySide, visible, applying;
    private Device device;
    private Overview ram, disk;
    private TaskList list;
    private TextView subtitle, emptyText, proceed, headerVersion;
    private LinearLayout actions, refresh;
    private Dialog confirm;
    private final TextView[] chips=new TextView[3];
    private final Items items=new Items();
    private Dashboard geometry;
    private final Dashboard.Picker<Device.Entry> picker=new Dashboard.Picker<Device.Entry>();
    private final HashSet<Device.Entry> selected=picker.selected;
    private final Handler main=new Handler();
    private final LruCache<String,Bitmap> icons=new LruCache<String,Bitmap>(16);
    private HandlerThread iconThread;
    private Handler iconWorker;
    private Scan scan;
    private CleanOverlay overlay;
    private CleanJob job;
    private TextView quick;
    private Device.Page inventory;
    private Junk.Kind filter;
    private String fileHint="";
    private boolean reading;
    private boolean television,remote;
    private float viewingScale=1f;
    private int safeX,safeY,heldCode,heldDevice;
    private View[] nodes;
    private View heldView;
    private Device.Entry heldItem;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        device=new Device(this);
        iconThread=new HandlerThread("Care-Icons",android.os.Process.THREAD_PRIORITY_BACKGROUND);
        iconThread.start();
        iconWorker=new Handler(iconThread.getLooper());
        Configuration config=getResources().getConfiguration();
        screenW=config.screenWidthDp;
        screenH=config.screenHeightDp;
        television=(config.uiMode&Configuration.UI_MODE_TYPE_MASK)==Configuration.UI_MODE_TYPE_TELEVISION
                || getPackageManager().hasSystemFeature("android.hardware.type.television")
                || getPackageManager().hasSystemFeature("android.software.leanback")
                || !getPackageManager().hasSystemFeature("android.hardware.touchscreen");
        remote=television || config.navigation==Configuration.NAVIGATION_DPAD;
        viewingScale=Dashboard.viewingScale(television,screenW,screenH);
        screenW=Math.round(screenW/viewingScale);
        screenH=Math.round(screenH/viewingScale);
        if(television){
            safeX=Dashboard.safeX(screenW);
            safeY=Dashboard.safeY(screenH);
            screenW-=2*safeX;screenH-=2*safeY;
        }
        tab=saved==null ? Device.TASKS : saved.getInt("tab",Device.TASKS);
        geometry=new Dashboard(screenW,screenH);
        sideBySide=geometry.landscape;
        compact=geometry.compact;
        inset=geometry.inset;
        FrameLayout root=new FrameLayout(this);
        FrameLayout.LayoutParams panelParams=new FrameLayout.LayoutParams(MATCH,MATCH);
        panelParams.setMargins(dp(safeX),dp(safeY),dp(safeX),dp(safeY));
        root.addView(layout(),panelParams);
        overlay=new CleanOverlay(this);
        root.addView(overlay,new FrameLayout.LayoutParams(MATCH,MATCH));
        overlay.onDetails=new Runnable() {
            @Override public void run() { openPendingTasks(); }
        };
        overlay.onDismiss=new Runnable() {
            @Override public void run() {
                if (job==null) return;
                job.attach(null);
                job=null;
                applying=false;
                reload();
                focusTab();
            }
        };
        setContentView(root);
        job=(CleanJob)getLastNonConfigurationInstance();
        applying=job!=null;
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return job;
    }

    @Override protected void onSaveInstanceState(Bundle bundle) {
        super.onSaveInstanceState(bundle);
        bundle.putInt("tab",tab);
    }

    @Override protected void onResume() {
        super.onResume();
        visible=true;
        if (job!=null) job.attach(overlay);
        else { reload();focusTab(); }
    }

    @Override protected void onPause() {
        visible=false;
        releaseKey();
        list.cancelSwipe();
        if (job!=null) job.attach(null);
        if (reading) {
            reading=false;
            overlay.dismiss();
        }
        if (scan!=null) scan.cancel(true);
        if (confirm!=null) confirm.dismiss();
        picker.reset();
        super.onPause();
    }

    @Override protected void onDestroy() {
        iconWorker.removeCallbacksAndMessages(null);
        iconThread.quit();
        main.removeCallbacksAndMessages(null);
        icons.evictAll();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (applying) {
            if (overlay.isResult()) overlay.dismiss();
            return;
        }
        if (reading) {
            if (scan!=null) scan.cancel(true);
            scan=null;
            reading=false;
            overlay.dismiss();
            emptyText.setText("扫描已取消，点刷新重试");
            subtitle.setText("扫描已取消");
            focusTab();
            return;
        }
        if (selected.isEmpty()) super.onBackPressed();
        else clearSelection();
    }

    private boolean canFilter() {
        return tab==Device.FILES && inventory!=null && !inventory.rows.isEmpty()
                && selected.isEmpty() && !applying && !reading;
    }

    private void updateHint() {
        if(tab==Device.TASKS) {
            subtitle.setText(remote?(selected.isEmpty()?"确定选择或管理   ·   右键更多":"确定增减选择   ·   右键去确认"):
                    selected.isEmpty()?"左右滑动清理，长按调整保护":"点按增减选择，取消后可滑动清理");
        } else if(tab==Device.APPS) {
            subtitle.setText(remote?"确定打开系统详情   ·   右键查看版本与保护":"点按系统详情，长按查看版本与保护");
        } else if(inventory!=null && !inventory.rows.isEmpty()){
            if(remote && !selected.isEmpty())subtitle.setText("确定增减选择   ·   右键去确认");
            else subtitle.setText(fileHint);
        }
    }

    private void releaseKey() {
        if(heldView!=null)heldView.setPressed(false);
        heldView=null;heldItem=null;
    }

    private int focusedNode() {
        for(int i=0;i<nodes.length;i++)if(nodes[i].isFocused())return i;
        return -1;
    }

    private void focusNode(int target) {
        if(target<0 || target>=nodes.length)return;
        View v=nodes[target];
        if(!v.isEnabled() || !v.isShown() || !v.isFocusable())v=chips[tab];
        v.requestFocusFromTouch();
        if(v==list && list.getSelectedItemPosition()<0 && items.getCount()>0)list.setSelection(0);
    }

    private void focusTab() {
        if(remote && visible && !applying && !reading)focusNode(FocusRoute.TAB+tab);
    }

    private Device.Entry focusedRow() {
        int row=list.getSelectedItemPosition();
        return row<0 || row>=items.getCount()?null:items.getItem(row);
    }

    private void more() {
        Device.Entry item=focusedRow();
        if(item==null)return;
        if(item.junk==null)manage(item);
        else openMenu(menu(item.title,item.junk.relative+"\n\n"+item.detail));
    }

    private void clickEntry(Device.Entry entry) {
        if(tab==Device.APPS)details(entry);
        else if(picker.toggle(entry,entry.lock!=null))updateAction();
        else manage(entry);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN) {
            releaseKey();
            if(remote && !television){remote=false;updateHint();}
        }
        return super.dispatchTouchEvent(e);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if(!hasFocus)releaseKey();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if(!visible || overlay==null)return super.dispatchKeyEvent(event);
        int code=event.getKeyCode();
        boolean menuKey=code==KeyEvent.KEYCODE_MENU;
        boolean ok=RemoteDialog.ok(code),arrow=RemoteDialog.arrow(code);
        if(overlay.getVisibility()==View.VISIBLE) {
            releaseKey();
            if(menuKey || overlay.handleRemote(event))return true;
            return super.dispatchKeyEvent(event);
        }
        if(!ok && !arrow && !menuKey)return super.dispatchKeyEvent(event);
        if(applying || reading || (confirm!=null && confirm.isShowing()))return true;
        if(!remote){remote=true;updateHint();}
        int node=focusedNode();
        if(event.getAction()==KeyEvent.ACTION_UP) {
            if(ok) {
                Device.Entry item=heldItem;
                boolean accept=!event.isCanceled() && heldCode==code && heldDevice==event.getDeviceId()
                        && node>=0 && heldView==nodes[node] && heldView.isShown() && heldView.isEnabled();
                releaseKey();
                if(accept) {
                    if(node!=FocusRoute.LIST)nodes[node].performClick();
                    else if(item!=null && item==focusedRow())clickEntry(item);
                }
            }
            return true;
        }
        if(event.getAction()!=KeyEvent.ACTION_DOWN)return true;
        if(node<0){focusTab();return true;}
        if(ok) {
            if(event.getRepeatCount()==0) {
                releaseKey();
                heldView=nodes[node];heldCode=code;heldDevice=event.getDeviceId();
                if(node==FocusRoute.LIST)heldItem=focusedRow();
                else heldView.setPressed(true);
            }
            return true;
        }
        releaseKey();
        if(menuKey) {
            if(event.getRepeatCount()==0) {
                if(node==FocusRoute.LIST)more();
                else if(canFilter())chooseCategory();
            }
            return true;
        }
        int dir=code==KeyEvent.KEYCODE_DPAD_UP?FocusRoute.UP:
                code==KeyEvent.KEYCODE_DPAD_DOWN?FocusRoute.DOWN:
                code==KeyEvent.KEYCODE_DPAD_LEFT?FocusRoute.LEFT:FocusRoute.RIGHT;
        int next=FocusRoute.next(node,dir,tab,sideBySide,canFilter(),!selected.isEmpty(),
                list.getSelectedItemPosition(),items.getCount());
        if(next==FocusRoute.NATIVE_SCROLL)return super.dispatchKeyEvent(event);
        if(next==FocusRoute.CONTEXT){if(event.getRepeatCount()==0)more();return true;}
        if(next!=node)focusNode(next);
        return true;
    }

    private LinearLayout layout() {
        LinearLayout root=box(false);
        int edge=dp(inset);
        root.setPadding(edge,dp(compact?2:7),edge,edge);
        LinearLayout header=box(true);
        // Centre the icon and the title's own line box, independent of the other text baselines.
        header.setBaselineAligned(false);
        header.setGravity(Gravity.CENTER_VERTICAL);
        boolean narrow=screenW<350;
        int buttonHeight=compact?40:45;
        int refreshWidth=screenW>=485?88:buttonHeight;
        int exitWidth=screenW>=535?82:buttonHeight;
        int buttonGap=narrow?6:10;
        int quickWidth=narrow?82:screenW<415?96:114;
        LinearLayout about=box(true);
        about.setBaselineAligned(false);
        about.setGravity(Gravity.CENTER_VERTICAL);
        int focusPad=dp(6);
        about.setPadding(focusPad,0,focusPad,0);
        about.setBackground(button(Color.TRANSPARENT,PALE,14));
        about.setContentDescription("关于 Hoax Care");
        bind(about,new Runnable() { @Override public void run() { showAbout(); } });
        // Keep the entire focus stroke inside the header's clip bounds.
        header.addView(about,new LayoutParams(AUTO,dp(buttonHeight+2)));
        ImageView symbol=new ImageView(this);
        symbol.setImageResource(R.drawable.ic_care);
        symbol.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSide=dp(compact?31:36);
        LayoutParams iconBox=new LayoutParams(iconSide,iconSide);
        iconBox.rightMargin=dp(narrow?7:9);
        about.addView(symbol,iconBox);
        TextView name=text("Hoax Care",narrow?17:compact?22:25,INK,true);
        name.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);
        int room=dp(screenW)-2*edge-iconSide-iconBox.rightMargin-2*focusPad-dp(narrow?1:5)
                -dp(refreshWidth)-2*dp(buttonGap)-dp(quickWidth)-dp(exitWidth);
        if (room<dp(32)) {
            name.setText("");
            iconBox.rightMargin=0;
        } else if (room<dp(78)) name.setText("Care");
        float natural=name.getPaint().measureText(name.getText().toString());
        if (room>0 && room<natural)
            name.setTextSize(TypedValue.COMPLEX_UNIT_PX,name.getTextSize()*room/natural);
        about.addView(name,new LayoutParams(AUTO,AUTO));
        if (room>=natural+dp(26)) {
            gap(about,7,true);
            about.addView(new Mark(this,Mark.INFO),new LayoutParams(dp(18),dp(18)));
        }
        headerVersion=text("",13,GRAY,false);
        headerVersion.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        headerVersion.setPadding(0,0,dp(14),0);
        header.addView(headerVersion,grow(true));
        refresh=box(true);
        refresh.setBaselineAligned(false);
        refresh.setGravity(Gravity.CENTER);
        refresh.setBackground(button(WHITE,PALE,22));
        refresh.addView(new Mark(this,Mark.REFRESH),new LayoutParams(dp(19),dp(19)));
        TextView label=text("刷新",15,PRIMARY,true);
        label.setPadding(dp(6),0,0,0);
        if (refreshWidth>buttonHeight) refresh.addView(label);
        refresh.setContentDescription("刷新数据");
        bind(refresh,new Runnable() { @Override public void run() { reload(tab==Device.FILES); } });
        header.addView(refresh,new LayoutParams(dp(refreshWidth),dp(buttonHeight)));
        gap(header,buttonGap,true);
        quick=action("一键清理",true);
        quick.setContentDescription("一键清理过期缓存和可回收后台，长按查看范围");
        bind(quick,new Runnable() { @Override public void run() {
            if (!visible || applying || reading || !selected.isEmpty()) return;
            if(remote || television)reviewQuick();
            else apply(CleanJob.QUICK,new ArrayList<Device.Entry>());
        } });
        quick.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View view) {
                toast("清理满 14 天的缩略图和图片缓存，并请求回收后台。手动解除保护的播放器和导航也会参与。");
                return true;
            }
        });
        header.addView(quick,new LayoutParams(dp(quickWidth),dp(buttonHeight)));
        gap(header,buttonGap,true);
        LinearLayout exit=box(true);
        exit.setGravity(Gravity.CENTER);
        exit.setBaselineAligned(false);
        exit.setBackground(button(WHITE,PALE,22));
        exit.addView(new Mark(this,Mark.EXIT),new LayoutParams(dp(20),dp(20)));
        if (exitWidth>buttonHeight) {
            gap(exit,5,true);
            exit.addView(text("退出",15,GRAY,true));
        }
        exit.setContentDescription("退出 Hoax Care");
        bind(exit,new Runnable() { @Override public void run() {
            if (visible && !applying && !reading) finish();
        } });
        header.addView(exit,new LayoutParams(dp(exitWidth),dp(buttonHeight)));
        root.addView(header,new LayoutParams(MATCH,dp(geometry.headerHeight)));
        gap(root,compact?4:10,false);

        LinearLayout body=box(sideBySide);
        root.addView(body,grow(false));
        LinearLayout metrics=box(!sideBySide);
        ram=new Overview(this,true);
        disk=new Overview(this,false);
        bind(ram,new Runnable() { @Override public void run() { change(Device.TASKS); } });
        bind(disk,new Runnable() { @Override public void run() { change(Device.FILES); } });
        metrics.addView(ram,grow(!sideBySide));
        gap(metrics,inset,!sideBySide);
        metrics.addView(disk,grow(!sideBySide));
        body.addView(metrics,sideBySide?new LayoutParams(dp(geometry.railWidth),MATCH):
                new LayoutParams(MATCH,dp(geometry.metricsHeight)));
        gap(body,inset,sideBySide);
        LinearLayout panel=box(false);
        panel.setBackground(round(WHITE,compact?19:23));
        panel.setPadding(dp(8),dp(8),dp(8),dp(8));
        body.addView(panel,grow(sideBySide));

        LinearLayout tabs=box(true);
        tabs.setBackground(round(0xFFF0F3F9,16));
        tabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        for (int i=0;i<TABS.length;i++) {
            final int which=i;
            chips[i]=text(TABS[i],screenW<350?13:compact?14:16,GRAY,true);
            chips[i].setGravity(Gravity.CENTER);
            bind(chips[i],new Runnable() { @Override public void run() { change(which); } });
            tabs.addView(chips[i],grow(true));
        }
        panel.addView(tabs,new LayoutParams(MATCH,dp(geometry.tabsHeight)));
        subtitle=text("",compact?12:13,GRAY,false);
        subtitle.setPadding(dp(10),0,dp(5),0);
        subtitle.setBackground(button(Color.TRANSPARENT,PALE,12));
        subtitle.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(subtitle,new LayoutParams(MATCH,dp(geometry.hintHeight)));
        bind(subtitle,new Runnable() { @Override public void run() {
            if (tab==Device.FILES && inventory!=null && !inventory.rows.isEmpty() &&
                    selected.isEmpty() && !applying && !reading) chooseCategory();
        } });

        subtitle.setFocusable(false);
        FrameLayout stage=new FrameLayout(this);
        stage.addView(emptyState(),new FrameLayout.LayoutParams(MATCH,MATCH));
        list=new TaskList(this,new TaskList.Listener() {
            @Override public boolean enabled() {
                return visible && tab==Device.TASKS && !applying && !reading && selected.isEmpty()
                        && (confirm==null || !confirm.isShowing());
            }
            @Override public void release(Device.Entry entry) {
                if (!enabled()) return;
                if (!entry.canReviewTask()) { manage(entry); return; }
                apply(CleanJob.SWIPE,java.util.Collections.singletonList(entry));
            }
        });
        list.setAdapter(items);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setDivider(new ColorDrawable(0xFFEDF0F6));
        list.setDividerHeight(Math.max(1,dp(.75f)));
        list.setSelector(round(0xFFEAF0FE,13));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setEmptyView(stage.getChildAt(0));
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p,View view,int position,long id) {
                if (applying || reading || position<0 || position>=items.getCount()) return;
                clickEntry(items.getItem(position));
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> parent,View view,int pos,long id) {
                if (applying || reading || pos<0 || pos>=items.getCount()) return false;
                list.cancelSwipe();
                Device.Entry item=items.getItem(pos);
                if (item.junk!=null) toast(item.junk.relative);
                else manage(item);
                return true;
            }
        });
        stage.addView(list,new FrameLayout.LayoutParams(MATCH,MATCH));
        panel.addView(stage,grow(false));

        actions=box(true);
        actions.setPadding(dp(3),dp(5),dp(3),0);
        TextView clear=action("取消",false);
        bind(clear,new Runnable() { @Override public void run() { clearSelection(); } });
        actions.addView(clear,new LayoutParams(dp(73),MATCH));
        gap(actions,8,true);
        proceed=action("",true);
        bind(proceed,new Runnable() { @Override public void run() { review(); } });
        actions.addView(proceed,grow(true));
        actions.setVisibility(View.GONE);
        panel.addView(actions,new LayoutParams(MATCH,dp(geometry.actionsHeight)));
        nodes=new View[]{refresh,quick,exit,ram,disk,chips[0],chips[1],chips[2],
                subtitle,list,clear,proceed,about};
        return root;
    }

    private LinearLayout emptyState() {
        LinearLayout center=box(false);
        center.setGravity(Gravity.CENTER);
        if (screenH>=380) {
            Mark glyph=new Mark(this,Mark.STACK);
            glyph.setBackground(round(PALE,18));
            glyph.setPadding(dp(10),dp(10),dp(10),dp(10));
            FrameLayout art=new FrameLayout(this);
            art.setBackground(round(PALE,20));
            art.addView(glyph,new FrameLayout.LayoutParams(dp(33),dp(33),Gravity.CENTER));
            center.addView(art,new LayoutParams(dp(61),dp(61)));
            gap(center,11,false);
        }
        emptyText=text("",15,GRAY,true);
        emptyText.setSingleLine(false);
        emptyText.setMaxLines(3);
        emptyText.setGravity(Gravity.CENTER);
        center.addView(emptyText,new LayoutParams(MATCH,AUTO));
        return center;
    }

    private void change(int which) {
        if (applying || reading) return;
        tab=which;
        filter=null;
        reload(tab==Device.FILES);
    }

    private void reload() { reload(false); }

    private void reload(boolean animate) {
        if (!visible || applying || reading) return;
        list.cancelSwipe();
        if (scan!=null) scan.cancel(true);
        releaseKey();
        if (confirm!=null) confirm.dismiss();
        for (int i=0;i<TABS.length;i++) {
            boolean active=tab==i;
            chips[i].setTextColor(active?WHITE:GRAY);
            chips[i].setSelected(active);
            chips[i].setBackground(button(active?PRIMARY:Color.TRANSPARENT,active?0xFF2648C4:PALE,13));
        }
        iconWorker.removeCallbacksAndMessages(null);
        items.rows.clear();
        inventory=null;
        clearSelection();
        emptyText.setText("正在读取…");
        subtitle.setTextColor(GRAY);
        if(tab!=Device.APPS)headerVersion.setText("");
        if(tab==Device.FILES)subtitle.setText("正在分类扫描…");
        else updateHint();
        reading=animate && tab==Device.FILES;
        if (reading) overlay.start(true,"正在扫描","检查图片缓存、临时文件和下载目录");
        scan=new Scan(tab);
        scan.execute();
    }

    private final class Scan extends AsyncTask<Void,Void,Device.Page> {
        final int page;
        final long showAfter;
        Scan(int page) {
            this.page=page;
            showAfter=android.os.SystemClock.uptimeMillis()+(reading?480:0);
        }
        @Override protected Device.Page doInBackground(Void... unused) { return device.scan(page); }
        @Override protected void onPostExecute(final Device.Page result) {
            if (showAfter<=android.os.SystemClock.uptimeMillis()) display(result);
            else main.postAtTime(new Runnable() {
                @Override public void run() { display(result); }
            },showAfter);
        }
        private void display(Device.Page result) {
            if (!visible || scan!=this || tab!=page || isCancelled() || applying) return;
            if (reading) {
                reading=false;
                overlay.dismiss();
                focusTab();
            }
            ram.update(result.ramFree,result.ramTotal);
            disk.update(result.diskFree,result.diskTotal);
            emptyText.setText(result.error!=null ? result.error : tab==Device.TASKS ?
                    "暂无第三方后台应用" : tab==Device.FILES ? (result.warning==null?"没有符合条件的旧文件":result.warning) : "暂未找到第三方应用");
            if (tab==Device.FILES) {
                inventory=result;
                showFiles();
                return;
            }
            if (tab==Device.TASKS && result.warning!=null) subtitle.setText(result.warning);
            if (page==Device.APPS && screenW>=650 && result.careVersion!=null &&
                    headerVersion.getPaint().measureText(result.careVersion)<=
                            headerVersion.getWidth()-headerVersion.getPaddingRight())
                headerVersion.setText(result.careVersion);
            items.rows.addAll(result.rows);
            items.notifyDataSetChanged();
            list.setSelection(0);
        }
    }

    private void showFiles() {
        items.rows.clear();
        long total=0;
        for (Device.Entry row : inventory.rows) {
            if (filter!=null && row.junk.kind!=filter) continue;
            items.rows.add(row);
            total+=row.size;
        }
        if (items.rows.isEmpty() && filter!=null) {
            filter=null;
            showFiles();
            return;
        }
        String hint=(filter==null?"全部分类":filter.title)+" ▾    "+items.rows.size()+" 项 · "+Device.bytes(total);
        if (inventory.warning!=null) hint+="    "+inventory.warning;
        fileHint=inventory.error!=null?"扫描未完成":items.rows.isEmpty()?"扫描完成":hint;
        subtitle.setText(fileHint);
        subtitle.setTextColor(items.rows.isEmpty()?GRAY:PRIMARY);
        clearSelection();
        list.setSelection(0);
    }

    private void showAbout() {
        if (!visible || applying || reading || (confirm!=null && confirm.isShowing())) return;
        String version="暂时无法读取版本";
        try {
            PackageInfo pkg=getPackageManager().getPackageInfo(getPackageName(),0);
            version=new AppVersion(pkg.versionName,pkg.versionCode).detail;
        } catch (PackageManager.NameNotFoundException ignored) {
        } catch (RuntimeException ignored) {}
        LinearLayout panel=menuPanel();
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo=new ImageView(this);
        logo.setImageResource(R.drawable.ic_care);
        int side=dp(compact?40:58);
        panel.addView(logo,new LayoutParams(side,side));
        gap(panel,compact?6:12,false);
        TextView name=text("Hoax Care",compact?20:24,INK,true);
        name.setGravity(Gravity.CENTER);
        panel.addView(name,new LayoutParams(MATCH,AUTO));
        gap(panel,5,false);
        TextView info=text(version,compact?14:16,GRAY,false);
        paragraph(info);
        info.setGravity(Gravity.CENTER);
        panel.addView(info,new LayoutParams(MATCH,AUTO));
        gap(panel,compact?4:12,false);
        option(panel,"关闭",true,null);
        showMenu(panel,328);
    }

    private LinearLayout menuPanel() {
        confirm=new Dialog(this,android.R.style.Theme_Holo_Light_Dialog_NoActionBar);
        confirm.requestWindowFeature(Window.FEATURE_NO_TITLE);
        confirm.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        ScrollView scroll=new ScrollView(this);
        scroll.setBackground(round(WHITE,23));
        LinearLayout options=box(false);
        int padding=dp(compact?14:20);
        options.setPadding(padding,padding,padding,padding);
        scroll.addView(options,new FrameLayout.LayoutParams(MATCH,AUTO));
        confirm.setContentView(scroll);
        return options;
    }

    private LinearLayout menu(String title,String note) {
        LinearLayout options=menuPanel();
        options.addView(text(title,compact?19:21,INK,true),new LayoutParams(MATCH,AUTO));
        gap(options,8,false);
        TextView info=text(note,compact?14:15,GRAY,false);
        paragraph(info);
        options.addView(info,new LayoutParams(MATCH,AUTO));
        gap(options,5,false);
        return options;
    }

    private void option(LinearLayout options,String name,boolean primary,final Runnable onClick) {
        gap(options,8,false);
        TextView item=action(name,primary);
        bind(item,new Runnable() {
            @Override public void run() {
                confirm.dismiss();
                if (onClick!=null && visible && !applying) onClick.run();
            }
        });
        options.addView(item,new LayoutParams(MATCH,dp(compact?42:48)));
    }

    private void openMenu(LinearLayout options) {
        option(options,"取消",false,null);
        showMenu(options,416);
    }

    private void showMenu(LinearLayout options,int width) {
        confirm.show();
        confirm.getWindow().setLayout(dp(Math.min(screenW-24,width)),AUTO);
        new RemoteDialog(confirm,options,null,remote);
    }

    private void chooseCategory() {
        LinearLayout options=menu("文件分类","绿色标签可一键清理。蓝色标签需要手动确认，长按文件查看路径。");
        category(options,null);
        for (Junk.Kind kind : Junk.Kind.values()) category(options,kind);
        openMenu(options);
    }

    private void category(LinearLayout options,final Junk.Kind kind) {
        int count=0;
        long bytes=0;
        for (Device.Entry row : inventory.rows) if (kind==null || row.junk.kind==kind) {
            count++;
            bytes+=row.size;
        }
        if (count==0) return;
        String name=(kind==null?"全部分类":kind.title)+"   "+count+" 项 · "+Device.bytes(bytes);
        option(options,name,filter==kind,new Runnable() {
            @Override public void run() {
                filter=kind;
                showFiles();
            }
        });
    }

    private void manage(final Device.Entry item) {
        String note=item.management;
        if (item.canToggle) {
            if (item.protectedApp) note+="\n解除保护后，可回收的后台会参与一键清理，也可以左右滑动清除。";
            else if (item.autoRole) note+="\n滑动或一键清理时会重新检查。系统可能再次启动后台服务。";
            if (item.lock!=null || item.autoRole)
                note+="\n如需立即停止，请进入系统详情，点「强行停止」。这会中断正在运行的服务。";
        }
        LinearLayout options=menu(item.title,note);
        if (item.canToggle) option(options,item.protectedApp?"解除保护":"加入保护",item.protectedApp,
                new Runnable() {
                    @Override public void run() {
                        toast(device.toggleProtection(item));
                        reload();
                    }
                });
        if (tab==Device.TASKS && item.canReviewTask() && selected.isEmpty()) {
            option(options,"复查并回收后台",false,new Runnable() {
                @Override public void run() {
                    if(tab==Device.TASKS && items.rows.contains(item)){
                        ask("回收 "+item.title+"？","将重新核对当前播放与服务状态，系统仍可能重启应用。",
                                item.detail,"确认回收",false,1,new Runnable() {
                            @Override public void run(){apply(CleanJob.SWIPE,java.util.Collections.singletonList(item));}
                        });
                    }
                }
            });
        }
        option(options,item.canToggle && (item.autoRole || item.lock!=null) ?
                "系统详情 · 强行停止" : "系统应用详情",!item.protectedApp,new Runnable() {
            @Override public void run() { details(item); }
        });
        openMenu(options);
    }

    private void openPendingTasks() {
        if (job==null || !overlay.isResult() || !visible) return;
        List<Device.Entry> pending=job.followUp();
        if (pending.isEmpty()) return;
        overlay.dismiss();
        if (pending.size()==1) { details(pending.get(0)); return; }
        LinearLayout options=menu("选择应用","点按进入系统详情。强行停止会中断应用和正在运行的服务。");
        for (final Device.Entry row : pending) {
            option(options,row.title,false,new Runnable() {
                @Override public void run() { details(row); }
            });
        }
        openMenu(options);
    }

    private void details(Device.Entry item) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package",item.packageName,null)));
        } catch (RuntimeException missing) { toast("设备没有提供应用详情页"); }
    }

    private void clearSelection() {
        picker.reset();
        updateAction();
    }

    private void updateAction() {
        boolean leaveActions=actions.hasFocus() && selected.isEmpty();
        if(tab!=Device.APPS)updateHint();
        subtitle.setFocusable(canFilter());
        quick.setEnabled(selected.isEmpty() && !applying);
        quick.setAlpha(quick.isEnabled()?1f:.4f);
        actions.setVisibility(selected.isEmpty()?View.GONE:View.VISIBLE);
        subtitle.setVisibility(geometry.hideHintOnSelection && !selected.isEmpty()?View.GONE:View.VISIBLE);
        if (!selected.isEmpty()) {
            long bytes=0;
            for (Device.Entry entry : selected) bytes+=entry.size;
            if (screenW<350) proceed.setText((tab==Device.FILES ? "删除 " : "结束 ")+selected.size()+" 项");
            else proceed.setText(tab==Device.FILES ? "删除 "+selected.size()+" 项 · "+Device.bytes(bytes)
                    : "结束 "+selected.size()+" 个任务");
            proceed.setBackground(button(tab==Device.FILES?RED:PRIMARY,0xFF293855,16));
        }
        items.notifyDataSetChanged();
        if(leaveActions && remote)focusNode(items.getCount()==0?FocusRoute.TAB+tab:FocusRoute.LIST);
    }

    private void reviewQuick() {
        ask("开始一键清理？","将永久删除满 14 天的旧缩略图和符合规则的图片缓存，并请求回收可清理的后台。",
                "手动解除保护的应用也会复查。安装包、下载文件和日志保留。","开始清理",true,2,new Runnable(){
            @Override public void run(){apply(CleanJob.QUICK,new ArrayList<Device.Entry>());}
        });
    }

    private void review() {
        if (applying || selected.isEmpty() || (tab!=Device.FILES && tab!=Device.TASKS)) return;
        final int page=tab;
        final boolean files=page==Device.FILES;
        final ArrayList<Device.Entry> approved=new ArrayList<Device.Entry>();
        StringBuilder names=new StringBuilder();
        for (Device.Entry entry : items.rows) if (selected.contains(entry)) {
            approved.add(entry);
            if (names.length()>0) names.append("\n\n");
            names.append(files?entry.junk.relative:entry.title).append("\n").append(entry.detail);
        }
        if (approved.isEmpty()) return;
        int count=approved.size();
        ask(files?"删除 "+count+" 个文件？":"结束 "+count+" 个后台应用？",
                files?"将永久删除下列文件，无法撤销。请核对路径，未完成的下载可能无法继续。"
                     :"将请求系统结束所选任务。未保存的内容可能丢失，系统也可能重新启动应用。",
                names.toString(),files?"永久删除":"确认结束",files,count,new Runnable(){
            @Override public void run(){if(tab==page)apply(page,approved);}
        });
    }

    private void ask(String title,String description,String detail,String confirmLabel,
                     boolean destructive,int count,final Runnable approved) {
        confirm=new Dialog(this,android.R.style.Theme_Holo_Light_Dialog_NoActionBar);
        confirm.requestWindowFeature(Window.FEATURE_NO_TITLE);
        confirm.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        LinearLayout sheet=box(false);
        int pad=dp(compact?13:20);
        sheet.setPadding(pad,pad,pad,pad);
        sheet.setBackground(round(WHITE,23));
        TextView heading=text(title,compact?18:20,INK,true);
        sheet.addView(heading,new LayoutParams(MATCH,AUTO));
        gap(sheet,8,false);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=box(false);
        TextView warning=text(description,15,GRAY,false);
        paragraph(warning);
        body.addView(warning,new LayoutParams(MATCH,AUTO));
        gap(body,10,false);
        TextView entries=text(detail,15,INK,true);
        paragraph(entries);
        entries.setPadding(dp(12),dp(12),dp(12),dp(12));
        entries.setBackground(round(0xFFF2F5FA,14));
        body.addView(entries,new LayoutParams(MATCH,AUTO));
        scroll.addView(body);
        sheet.addView(scroll,new LayoutParams(MATCH,0,1));
        gap(sheet,12,false);
        LinearLayout choices=box(true);
        TextView cancel=action("取消",false);
        bind(cancel,new Runnable() { @Override public void run() { confirm.dismiss(); } });
        choices.addView(cancel,grow(true));
        gap(choices,10,true);
        TextView yes=action(confirmLabel,true);
        if (destructive) yes.setBackground(button(RED,0xFF96334D,16));
        bind(yes,new Runnable() { @Override public void run() {
            if (!visible || applying || reading) return;
            confirm.dismiss();
            approved.run();
        } });
        choices.addView(yes,grow(true));
        sheet.addView(choices,new LayoutParams(MATCH,dp(46)));
        confirm.setContentView(sheet);
        confirm.show();
        confirm.getWindow().setLayout(dp(Math.min(screenW-28,446)),dp(Math.min(screenH-24,246+42*count)));
        new RemoteDialog(confirm,choices,scroll,remote);
    }

    private static void paragraph(TextView t) {
        t.setSingleLine(false);
        t.setMaxLines(Integer.MAX_VALUE);
        t.setHorizontallyScrolling(false);
        t.setEllipsize(null);
        t.setLineSpacing(0,1.22f);
    }

    private void apply(final int page,final List<Device.Entry> entries) {
        if (!visible || applying || reading) return;
        applying=true;
        if (scan!=null) scan.cancel(true);
        clearSelection();
        job=new CleanJob(device,page,entries);
        job.attach(overlay);
        job.execute();
    }

    private final class Items extends BaseAdapter {
        final List<Device.Entry> rows=new ArrayList<Device.Entry>();
        @Override public int getCount() { return rows.size(); }
        @Override public Device.Entry getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int pos,View convert,ViewGroup parent) {
            Row row=convert==null?new Row():(Row)convert;
            row.display(getItem(pos));
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon;
        final TextView title,detail,badge,manage;
        final Mark mark;
        Row() {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            int p=dp(compact?7:9);
            setPadding(p,p,p,p);
            int side=dp(compact?36:42);
            FrameLayout image=new FrameLayout(getContext());
            icon=new ImageView(getContext());
            image.addView(icon,new FrameLayout.LayoutParams(MATCH,MATCH));
            badge=text("APK",12,PRIMARY,true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(round(PALE,13));
            image.addView(badge,new FrameLayout.LayoutParams(MATCH,MATCH));
            addView(image,new LayoutParams(side,side));
            LinearLayout labels=box(false);
            labels.setGravity(Gravity.CENTER_VERTICAL);
            labels.setPadding(dp(12),0,dp(9),0);
            title=text("",compact?16:17,INK,true);
            detail=text("",compact?12:13,GRAY,false);
            labels.addView(title,new LayoutParams(MATCH,AUTO));
            gap(labels,2,false);
            labels.addView(detail,new LayoutParams(MATCH,AUTO));
            addView(labels,new LayoutParams(0,AUTO,1));
            mark=new Mark(getContext(),Mark.BLANK);
            addView(mark,new LayoutParams(dp(25),dp(25)));
            manage=text("管理",compact?12:14,PRIMARY,true);
            manage.setGravity(Gravity.CENTER);
            manage.setBackground(round(PALE,13));
            addView(manage,new LayoutParams(dp(compact?45:56),dp(compact?28:32)));
        }

        void display(Device.Entry item) {
            animate().cancel();
            setTranslationX(0);
            final String pkg=item.packageName;
            title.setText(item.title);
            title.setEllipsize(pkg==null ? TextUtils.TruncateAt.MIDDLE : TextUtils.TruncateAt.END);
            detail.setText(item.detail);
            boolean checked=selected.contains(item);
            boolean managed=tab==Device.TASKS && item.lock!=null;
            manage.setVisibility(managed?View.VISIBLE:View.GONE);
            mark.setVisibility(managed?View.GONE:View.VISIBLE);
            mark.mode(tab==Device.APPS ? Mark.OPEN :
                    checked ? Mark.CHECK : Mark.BLANK);
            setContentDescription(item.title+"，"+item.detail+(checked?"，已选择":""));
            setBackgroundColor(checked?0xFFF2F6FF:Color.TRANSPARENT);
            badge.setVisibility(pkg==null ? View.VISIBLE : View.GONE);
            icon.setVisibility(pkg==null ? View.GONE : View.VISIBLE);
            icon.setTag(pkg);
            if (item.junk!=null) {
                badge.setText(item.junk.kind.badge);
                badge.setTextColor(item.quick?0xFF08745D:PRIMARY);
                badge.setBackground(round(item.quick?0xFFDCF6ED:PALE,13));
                return;
            }
            if (pkg==null) return;
            Bitmap cached=icons.get(pkg);
            icon.setImageBitmap(cached);
            if (cached!=null) return;
            final int side=Math.min(128,dp(42));
            iconWorker.post(new Runnable() {
                @Override public void run() {
                    try {
                        Drawable original=getPackageManager().getApplicationIcon(pkg);
                        final Bitmap logo=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888);
                        original.setBounds(0,0,side,side);
                        original.draw(new Canvas(logo));
                        main.post(new Runnable() { @Override public void run() {
                            if (!visible) return;
                            icons.put(pkg,logo);
                            if (pkg.equals(icon.getTag())) icon.setImageBitmap(logo);
                        } });
                    } catch (Exception ignored) {}
                }
            });
        }
    }

    private void toast(String message) {
        Toast.makeText(getApplicationContext(),message,Toast.LENGTH_LONG).show();
    }

    static float density(Context c) {
        float scale=c instanceof MainActivity?((MainActivity)c).viewingScale:1f;
        return scale*c.getResources().getDisplayMetrics().density;
    }
    private int dp(float value) { return Math.round(value*density(this)); }
    private static LayoutParams grow(boolean horizontal) {
        return horizontal ? new LayoutParams(0,MATCH,1) : new LayoutParams(MATCH,0,1);
    }
    private LinearLayout box(boolean horizontal) {
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        return v;
    }
    private TextView text(String s,int size,int color,boolean bold) {
        TextView v=new TextView(this);
        v.setText(s);
        v.setIncludeFontPadding(false);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP,size*viewingScale);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }
    private TextView action(String s,boolean solid) {
        TextView v=text(s,compact?15:16,solid?WHITE:PRIMARY,true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(button(solid?PRIMARY:PALE,solid?0xFF2242BF:0xFFD6E1F9,16));
        return v;
    }
    private void bind(View v,final Runnable task) {
        v.setFocusable(true);
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { task.run(); }
        });
    }
    private void gap(LinearLayout box,int size,boolean horizontal) {
        View spacer=new View(this);
        box.addView(spacer,horizontal?new LayoutParams(dp(size),1):new LayoutParams(1,dp(size)));
    }
    private GradientDrawable round(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(radius));
        bg.setColor(color);
        return bg;
    }
    private StateListDrawable button(int normal,int pressed,int radius) {
        StateListDrawable state=new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_pressed},round(pressed,radius));
        GradientDrawable focus=round(normal==Color.TRANSPARENT?PALE:normal,radius);
        boolean dark=normal==PRIMARY || normal==RED;
        focus.setStroke(Math.max(2,dp(3)),dark?0xFFFFC145:0xFF2156ED);
        state.addState(new int[]{android.R.attr.state_focused},focus);
        state.addState(new int[]{},round(normal,radius));
        return state;
    }
}
