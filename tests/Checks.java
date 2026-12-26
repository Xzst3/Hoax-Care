package cn.hoax.care;

import java.io.File;
import java.nio.file.Files;

public final class Checks {
    private static int checked;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Check " + (checked+1));
        checked++;
    }

    public static void main(String[] args) throws Exception {
        for (String name : new String[]{"Poweramp", "com.maxmpz.audioplayer", "xx.NISA", "OnStar", "com.autonavi",
                "安吉星", "高德地图", "Hoax 桌面", "车机服务", "网易云音乐", "android.launcher", "BT Music"}) {
            check(Policy.protectedName(name));
        }
        check(!Policy.protectedName("org.example.notes"));
        check(Policy.ordinaryBackground(400,false,false,false,false));
        check(Policy.ordinaryBackground(500,false,false,false,false));
        for (int imp : new int[]{0,100,125,130,150,170,200,300,350,600,1000})
            check(!Policy.ordinaryBackground(imp,false,false,false,false));
        check(!Policy.ordinaryBackground(400,true,false,false,false));
        check(!Policy.ordinaryBackground(400,false,true,false,false));
        check(!Policy.ordinaryBackground(400,false,false,true,false));
        check(!Policy.ordinaryBackground(400,false,false,false,true));
        check(Policy.validName("手机工具.APK"));
        for (String name : new String[]{".hidden.apk", "test.mp3", ".apk", "x.apk.zip", "../x.apk",
                "x\\y.apk", "x\nx.apk", "x\u202eexe.apk"}) check(!Policy.validName(name));
        File dir = Files.createTempDirectory("checks").toFile().getCanonicalFile();
        File file = new File(dir,"example.apk");
        check(Policy.Download.inspect(dir,file)==null);
        Files.write(file.toPath(),new byte[]{42});
        check(Policy.Download.inspect(dir,file)==null);
        Files.write(file.toPath(),new byte[]{80,75,3,4,42});
        check(Policy.Download.inspect(dir.getParentFile(),file)==null);
        Policy.Download item = Policy.Download.inspect(dir,file);
        check(item != null && item.unchanged(dir));
        Files.write(file.toPath(),new byte[]{80,75,3,4,42,43});
        check(!item.unchanged(dir));
        check(!item.unchanged(dir.getParentFile()));
        Dashboard.Picker<String> picker=new Dashboard.Picker<String>();
        check(!picker.toggle("protected",true) && picker.selected.isEmpty());
        check(picker.toggle("A",false) && picker.selected.contains("A"));
        check(picker.toggle("B",false) && picker.selected.size()==2);
        check(picker.toggle("A",false) && picker.selected.size()==1 && picker.selected.contains("B"));
        picker.reset();
        check(picker.selected.isEmpty());
        TaskSwipe swipe=new TaskSwipe();
        for (int density : new int[]{1,2,3}) {
            for (int width : new int[]{168,240,350,480,680,960}) {
                for (int direction : new int[]{-1,1}) {
                    float x=width*density*.5f;
                    int slop=8*density;
                    swipe.start(x,0,width*density,slop,density);
                    check(!swipe.move(x+direction*slop,0) && !swipe.ready());
                    check(!swipe.move(x+direction*slop,20*density) && !swipe.active);
                    check(!swipe.move(x+direction*x,20*density) && !swipe.ready());
                    swipe.start(x,0,width*density,slop,density);
                    check(swipe.move(x+direction*20*density,2*density) && !swipe.ready());
                    check(swipe.move(x+direction*.95f*x,2*density) && swipe.ready());
                    check(swipe.move(x+direction*.95f*x,x) && !swipe.ready());
                    check(swipe.move(x-direction*.95f*x,0) && !swipe.ready());
                    check(swipe.move(x+direction*.95f*x,0) && swipe.ready());
                    check(swipe.move(x,0) && !swipe.ready());
                    swipe.reset();
                    check(!swipe.ready() && !swipe.dragging() && !swipe.move(x,0));
                }
            }
        }
        for (int[] size : new int[][]{{320,216},{480,295},{533,296},{640,336},{800,456},
                {960,516},{1024,552},{1280,728},{240,296},{320,456},{360,592},{480,776},
                {600,936},{768,976}}) {
            int w=size[0], h=size[1];
            Dashboard layout=new Dashboard(w,h);
            check(layout.landscape==(w>h));
            int width=w-layout.inset*2-16;
            int height=h-layout.inset-(layout.compact?6:17)-layout.headerHeight-16;
            if (layout.landscape) width-=layout.railWidth+layout.inset;
            else height-=layout.metricsHeight+layout.inset;
            check((width-6)/3>=52);
            int list=height-layout.tabsHeight-layout.hintHeight;
            check(list>=48);
            check(list-layout.actionsHeight+(layout.hideHintOnSelection?layout.hintHeight:0)>=48);
        }
        System.out.println(checked + " checks passed");
    }
}
