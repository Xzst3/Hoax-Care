package cn.hoax.care;

import static cn.hoax.care.FocusRoute.*;

public final class RemoteChecks {
    static int checks;
    private static void check(boolean ok){
        if(!ok)throw new AssertionError("remote check "+(checks+1));
        checks++;
    }
    public static void main(String[] args) {
        for(int[] screen:new int[][]{{320,180},{360,216},{400,225},{480,272},{640,480},{720,480},{800,480},{960,540},
                {1024,768},{1280,720},{1366,768},{1920,1080},{3840,2160}}){
            int w=screen[0],h=screen[1];
            check(Dashboard.viewingScale(false,w,h)==1);
            float scale=Dashboard.viewingScale(true,w,h);
            w=Math.round(w/scale);h=Math.round(h/scale);
            check(scale>0 && w>=400 && h>=294);
            int safe=Dashboard.safeX(w);
            check(safe>=w/20 && safe<=w/20+1);
            w-=2*safe;
            h-=2*Dashboard.safeY(h);
            Dashboard layout=new Dashboard(w,h);
            int rows=h-layout.headerHeight-layout.inset-(layout.compact?22:33)-
                    layout.tabsHeight-layout.hintHeight-layout.actionsHeight;
            check(rows>=50 && layout.landscape);
            check(w-3*layout.inset-layout.railWidth-16>=210);
            check(2*safe+w<=Math.round(screen[0]/scale));
            check(layout.inset+safe>=Math.round((w+2*safe)*.05f));
        }
        for(boolean wide:new boolean[]{false,true})for(int tab=0;tab<3;tab++)
        for(int count:new int[]{0,1,2,48})for(boolean selection:new boolean[]{false,true}){
            if(selection && (count==0||tab==2))continue;
            boolean files=tab==1 && count>0 && !selection;
            boolean[] available={true,!selection,true,true,true,true,true,true,
                    files,count>0,selection,selection,true};
            check(available.length==COUNT);
            check(next(REFRESH,LEFT,tab,wide,files,selection,0,count)==ABOUT);
            check(next(ABOUT,RIGHT,tab,wide,files,selection,0,count)==REFRESH);
            check(next(ABOUT,DOWN,tab,wide,files,selection,0,count)==RAM);
            check(next(REFRESH,RIGHT,tab,wide,files,selection,0,count)==(selection?EXIT:QUICK));
            for(int start=0;start<COUNT;start++) {
                if(!available[start])continue;
                boolean[] seen=new boolean[COUNT];
                seen[start]=true;
                for(int n=0;n<COUNT;n++)for(int node=0;node<COUNT;node++)if(seen[node]){
                    for(int d=0;d<=DOWN;d++){
                        int target=next(node,d,tab,wide,files,selection,0,count);
                        if(target==CONTEXT){check(node==LIST&&d==RIGHT&&!selection);continue;}
                        if(target==NATIVE_SCROLL){check(node==LIST&&d==DOWN&&count>1);continue;}
                        check(target>=0&&target<COUNT&&available[target]);
                        seen[target]=true;
                    }
                }
                for(int node=0;node<COUNT;node++)check(seen[node]==available[node]);
            }
            if(count>0){
                check(next(LIST,RIGHT,tab,wide,files,selection,0,count)==(selection?REVIEW:CONTEXT));
                check(next(LIST,DOWN,tab,wide,files,selection,count-1,count)==(selection?REVIEW:LIST));
                check(next(LIST,UP,tab,wide,files,selection,0,count)==(files?FILTER:TAB+tab));
                if(count>1)check(next(LIST,UP,tab,wide,files,selection,1,count)==NATIVE_SCROLL);
            }
        }
        System.out.println(checks+" remote navigation checks passed");
    }
}
