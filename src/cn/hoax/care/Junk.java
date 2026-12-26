package cn.hoax.care;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for primary shared storage. Never recurse into arbitrary media or private data. */
final class Junk {
    private static final long DAY=86400000L;
    private static final int MAX_FILES=2000, MAX_VISITS=18000;
    private static final Pattern THUMB=Pattern.compile("[0-9]{1,20}\\.jpg|\\.thumbdata[0-9]+--?[0-9]+");
    private static final Pattern GLIDE=Pattern.compile("[0-9a-f]{64}\\.0");
    private static final Pattern PACKAGE=Pattern.compile("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+");
    private static final Pattern LOG=Pattern.compile(".+\\.log(?:\\.[0-9]{1,3})?");
    private static final Pattern EXCLUDED=Pattern.compile(".*(backup|restore|recovery|database|leveldb|webview|chrome|sqlite|shared_proto_db|备份|恢复|离线地图).*");

    enum Kind {
        THUMBNAIL("缩略图","缩略",14,true), CACHE("图片缓存","缓存",14,true),
        TEMP("临时文件","临时",7,false), INDEX("电脑索引","索引",7,false),
        LOGS("旧日志","日志",14,false), PART("未完成下载","残留",7,false),
        APK("安装包","APK",0,false);
        final String title, badge;
        final int days;
        final boolean quick;
        Kind(String title,String badge,int days,boolean quick) {
            this.title=title;
            this.badge=badge;
            this.days=days;
            this.quick=quick;
        }
    }

    static final class Item {
        final File file;
        final long bytes, modified;
        final String relative;
        final Kind kind;
        final boolean quick;
        private final File base;

        private Item(File root,File file,String relative,Kind kind,long length,long mtime) {
            base=root;
            this.file=file;
            this.relative=relative;
            this.kind=kind;
            bytes=length;
            modified=mtime;
            quick=kind.quick;
        }

        boolean remove(File root,Set<String> packages,long now,boolean quickOnly) throws IOException {
            if (!base.equals(root) || (quickOnly && !quick) || Thread.currentThread().isInterrupted()
                    || !root.equals(root.getCanonicalFile())) return false;
            Item fresh=inspect(root,relative,packages,now);
            return fresh!=null && fresh.kind==kind && fresh.bytes==bytes && fresh.modified==modified
                    && file.equals(fresh.file) && file.equals(file.getCanonicalFile())
                    && file.isFile() && !Thread.currentThread().isInterrupted() && file.delete();
        }
    }

    static final class Result {
        final ArrayList<Item> items=new ArrayList<Item>();
        boolean limited, inaccessible;
    }

    private final File root;
    private final Set<String> allowed;
    private final long now;
    private final Result result=new Result();
    private int visits;

    private Junk(File root,Set<String> allowed,long now) {
        this.root=root;
        this.allowed=allowed;
        this.now=now;
    }

    static Result scan(File root,Set<String> packages,long now) throws IOException {
        if (root==null || !root.isDirectory() || !root.equals(root.getCanonicalFile()))
            throw new IOException("Shared storage unavailable");
        Junk scan=new Junk(root,packages,now);
        scan.visit("DCIM/.thumbnails",0);
        scan.visit("Pictures/.thumbnails",0);
        scan.visit("Download",2);
        scan.visit("APK",1);
        for (String name : new String[]{"tmp","temp","log","logs"}) scan.visit(name,0);
        for (String name : new String[]{".DS_Store","Thumbs.db"}) scan.add(name);
        for (String pkg : packages) {
            if (scan.stopped()) break;
            if (!PACKAGE.matcher(pkg).matches()) continue;
            String cache="Android/data/"+pkg+"/cache";
            scan.visit(cache,0);
            scan.visit(cache+"/image_manager_disk_cache",0);
        }
        return scan.result;
    }

    private boolean stopped() {
        if (Thread.currentThread().isInterrupted()) return true;
        if (visits>=MAX_VISITS || result.items.size()>=MAX_FILES) result.limited=true;
        return result.limited;
    }

    private static boolean safeName(String name) {
        if (name.isEmpty() || name.equals(".") || name.equals("..")) return false;
        for (int i=0;i<name.length();i++) {
            char c=name.charAt(i);
            if (c=='/' || c=='\\' || Character.isISOControl(c) || Character.getType(c)==Character.FORMAT)
                return false;
        }
        return true;
    }

    private static boolean folderAllowed(String name) {
        String s=name.toLowerCase(Locale.US);
        return safeName(name) && !s.startsWith(".") && !EXCLUDED.matcher(s).matches()
                && !s.equals("android") && !s.equals("db") && !s.equals("data");
    }

    private void visit(String relative,int depth) {
        if (stopped()) return;
        try {
            File dir=new File(root,relative);
            if (!dir.isDirectory() || !dir.equals(dir.getCanonicalFile())) return;
            String[] names=dir.list();
            if (names==null || !dir.canWrite()) { result.inaccessible=true; return; }
            for (String name : names) {
                if (stopped()) return;
                visits++;
                if (!safeName(name)) continue;
                String child=relative+"/"+name;
                if (depth>0 && folderAllowed(name) && new File(dir,name).isDirectory())
                    visit(child,depth-1);
                else add(child);
            }
        } catch (IOException ex) { result.inaccessible=true; }
          catch (SecurityException ex) { result.inaccessible=true; }
    }

    private void add(String relative) {
        if (stopped()) return;
        try {
            Item item=inspect(root,relative,allowed,now);
            if (item!=null) result.items.add(item);
        } catch (IOException ex) { result.inaccessible=true; }
          catch (SecurityException ex) { result.inaccessible=true; }
    }

    private static Kind kind(String relative,Set<String> allowed) {
        String[] segments=relative.split("/");
        int n=segments.length;
        String name=segments[n-1].toLowerCase(Locale.US);
        String top=segments[0];
        if (!safeName(name) || EXCLUDED.matcher(name).matches()) return null;
        boolean download=top.equals("Download") && n>=2 && n<=4;
        boolean apkDir=top.equals("APK") && n>=2 && n<=3;
        if (download || apkDir) {
            for (int i=1;i<n-1;i++) if (!folderAllowed(segments[i])) return null;
            if (Policy.validName(name)) return Kind.APK;
        }
        if ((n==1 || download) && (name.equals(".ds_store") || name.equals("thumbs.db")))
            return Kind.INDEX;
        if (n==3 && (top.equals("DCIM") || top.equals("Pictures")) &&
                segments[1].equals(".thumbnails") && THUMB.matcher(name).matches()) return Kind.THUMBNAIL;
        if (name.startsWith(".")) return null;
        if (download && (name.endsWith(".part") || name.endsWith(".crdownload") ||
                name.endsWith(".download"))) return Kind.PART;
        boolean cache=(n==5 || n==6) && top.equals("Android") && segments[1].equals("data") &&
                allowed.contains(segments[2]) && segments[3].equals("cache");
        if (cache && n==6 && segments[4].equals("image_manager_disk_cache") &&
                GLIDE.matcher(name).matches()) return Kind.CACHE;
        if ((download || (cache && n==5) || (n==2 && (top.equals("tmp") || top.equals("temp")))) &&
                (name.endsWith(".tmp") || name.endsWith(".temp"))) return Kind.TEMP;
        if (n==2 && (top.equals("log") || top.equals("logs")) && LOG.matcher(name).matches())
            return Kind.LOGS;
        return null;
    }

    private static Item inspect(File root,String relative,Set<String> packages,long now) throws IOException {
        Kind type=kind(relative,packages);
        if (type==null) return null;
        File file=new File(root,relative);
        if (!file.isFile() || !file.canRead() || !file.equals(file.getCanonicalFile()) ||
                !file.getParentFile().canWrite()) return null;
        long modified=file.lastModified(), bytes=file.length();
        if (bytes<=0 || modified<=0 || modified>now || now-modified<type.days*DAY) return null;
        if (type==Kind.APK && Policy.Download.inspect(file.getParentFile(),file)==null) return null;
        return new Item(root,file,relative,type,bytes,modified);
    }
}
