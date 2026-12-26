package cn.hoax.care;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** JVM-only fixtures. No device paths, environment variables or caller-supplied roots. */
public final class JunkChecks {
    private static final long DAY=86400000L, NOW=1704067200000L;
    private static final String IMAGE="DCIM/.thumbnails/123.jpg";
    private static final String THUMB="Pictures/.thumbnails/.thumbdata3--1967290299";
    private static final String CACHE="Android/data/com.example/cache/";
    private static final String GLIDE="image_manager_disk_cache/"
            +"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef.0";
    private static final String APK="Download/old.apk";
    private static final Set<String> ALLOW=Collections.singleton("com.example");
    private static final Set<String> NONE=Collections.emptySet();
    private static final byte[] SAMPLE={1,2,3,4,5,6,7,8};
    // The existing Policy.Download requires a local ZIP header and a nonempty payload.
    private static final byte[] ARCHIVE={80,75,3,4,5,6,7,8};
    private static int checks;

    private static void check(boolean ok,String description) {
        if (!ok) throw new AssertionError(description);
        checks++;
    }

    /** Cleanup tracks only paths created by this case. Never walk an existing directory. */
    private static final class Fixture implements AutoCloseable {
        final Path root;
        final List<Path> own=new ArrayList<Path>();
        Fixture() throws IOException {
            root=Files.createTempDirectory("care-fixture-").toRealPath();
            own.add(root);
        }
        File put(String relative,long age,byte[] contents) throws IOException {
            Path target=root.resolve(relative).normalize();
            if (!target.startsWith(root) || target.equals(root))
                throw new IOException("Bad fixture path");
            Path p=root;
            for (Path part : root.relativize(target.getParent())) {
                p=p.resolve(part);
                if (!own.contains(p)) {
                    Files.createDirectory(p);
                    own.add(p);
                }
            }
            Files.createFile(target);
            own.add(target);
            Files.write(target,contents);
            Files.setLastModifiedTime(target,FileTime.fromMillis(NOW-age));
            return target.toFile();
        }
        File put(String relative,long age) throws IOException {
            return put(relative,age,SAMPLE);
        }
        Map<String,Junk.Item> scan(Set<String> packages) throws IOException {
            Junk.Result result=Junk.scan(root.toFile(),packages,NOW);
            check(!result.limited,"Unexpected scan limit on a small fixture");
            Map<String,Junk.Item> byPath=new HashMap<String,Junk.Item>();
            for (Junk.Item item : result.items) {
                String relative=item.relative.replace('\\','/');
                check(root.resolve(relative).equals(item.file.toPath()),"Wrong relative path "+relative);
                check(item.file.toPath().startsWith(root),"Escaped fixture "+relative);
                check(item.bytes==item.file.length(),"Wrong size "+relative);
                check(item.modified==item.file.lastModified(),"Wrong mtime "+relative);
                check(byPath.put(relative,item)==null,"Duplicate "+relative);
            }
            return byPath;
        }
        @Override public void close() throws IOException {
            for (int i=own.size()-1;i>=0;i--) Files.deleteIfExists(own.get(i));
        }
    }

    private static void classification() throws Exception {
        try (Fixture f=new Fixture()) {
            Set<String> quick=new HashSet<String>();
            for (String path : new String[]{IMAGE,THUMB,CACHE+GLIDE}) {
                f.put(path,14*DAY);
                quick.add(path);
            }
            Set<String> manual=new HashSet<String>();
            for (String path : new String[]{"Download/sub/n.part","Download/sub/n.crdownload",
                    "Download/sub/n.tmp","tmp/file.tmp","Download/.DS_Store","Download/Thumbs.db",
                    CACHE+"test.tmp"}) {
                f.put(path,7*DAY);
                manual.add(path);
            }
            f.put("logs/test.log",14*DAY);
            manual.add("logs/test.log");
            f.put(APK,60000L,ARCHIVE);
            manual.add(APK);
            List<File> ignored=new ArrayList<File>();
            for (String path : new String[]{"DCIM/Camera/123.jpg","Pictures/123.jpg",
                    "Music/song.mp3","Download/movie.mp4","Download/photo.jpg","Download/.nomedia",
                    "DCIM/.thumbnails/.nomedia","Download/invalid.apk","Download/sub/test.db",
                    "Download/backup/saved.tmp","Android/data/com.example/databases/db.tmp",
                    CACHE+"databases/db.tmp",CACHE+"backup/file.tmp",CACHE+"album.jpg",
                    "Android/data/com.unknown/cache/test.tmp","Android/data/com.maxmpz.audioplayer/cache/"+GLIDE,
                    "Android/data/com.autonavi/cache/test.tmp","Android/data/com.example2/cache/"+GLIDE})
                ignored.add(f.put(path,40*DAY));
            ignored.add(f.put("Download/new.part",7*DAY-60000L));
            ignored.add(f.put("tmp/new.tmp",7*DAY-60000L));
            ignored.add(f.put("logs/new.log",14*DAY-60000L));
            ignored.add(f.put("Pictures/.thumbnails/456.jpg",14*DAY-60000L));
            ignored.add(f.put(CACHE+"new.tmp",7*DAY-60000L));
            ignored.add(f.put("tmp/future.tmp",-DAY));
            ignored.add(f.put("tmp/unknown.tmp",NOW)); // mtime = zero

            Set<String> all=new HashSet<String>(manual);
            all.addAll(quick);
            Map<String,Junk.Item> rows=f.scan(ALLOW);
            check(all.equals(rows.keySet()),"Expected "+all+"; found "+rows.keySet());
            Map<String,Junk.Item> restricted=f.scan(NONE);
            check(!restricted.containsKey(CACHE+GLIDE) && !restricted.containsKey(CACHE+"test.tmp"),
                    "Unapproved package scanned");
            for (String path : manual) {
                Junk.Item item=rows.get(path);
                check(!item.quick,"Manual file in quick list "+path);
                check(!item.remove(f.root.toFile(),ALLOW,NOW,true),"Quick removed manual file "+path);
                check(item.file.isFile(),"Missing manual file "+path);
            }
            for (String path : quick) {
                Junk.Item item=rows.get(path);
                check(item.quick,"Eligible quick file missing "+path);
                check(item.remove(f.root.toFile(),ALLOW,NOW,true),"Quick removal failed "+path);
                check(!item.file.exists(),"Unexpected survivor "+path);
            }
            Map<String,Junk.Item> after=f.scan(ALLOW);
            check(after.keySet().equals(manual),"Manual list changed during quick cleanup");
            for (Junk.Item item : after.values()) {
                check(item.remove(f.root.toFile(),ALLOW,NOW,false),"Manual removal failed "+item.relative);
                check(!item.file.exists(),"Manual item not removed "+item.relative);
            }
            check(f.scan(ALLOW).isEmpty(),"Candidates remain after cleanup");
            for (File file : ignored) check(file.isFile(),"Unrelated file removed "+file);
        }
    }

    private static void refused(Junk.Item item,File root,Set<String> allow,long now,boolean quick,
                                String reason) throws IOException {
        check(!item.remove(root,allow,now,quick),"Failed to recheck "+reason);
        check(item.file.isFile(),"Original removed despite "+reason);
    }

    private static void revalidation() throws Exception {
        try (Fixture f=new Fixture(); Fixture other=new Fixture()) {
            f.put(IMAGE,14*DAY);
            File twin=other.put(IMAGE,14*DAY);
            f.put(CACHE+GLIDE,16*DAY);
            f.put(CACHE+"test.tmp",10*DAY);
            f.put("logs/test.log",40*DAY);
            f.put("Download/file.part",20*DAY);
            f.put(APK,10*DAY,ARCHIVE);
            Map<String,Junk.Item> rows=f.scan(ALLOW);
            check(rows.size()==6,"Revalidation fixture incomplete "+rows.keySet());
            File root=f.root.toFile();
            refused(rows.get(IMAGE),other.root.toFile(),ALLOW,NOW,true,"different root");
            check(twin.isFile(),"Operation crossed roots");
            refused(rows.get(IMAGE),root,ALLOW,NOW-DAY,true,"thumbnail age");
            refused(rows.get(CACHE+GLIDE),root,NONE,NOW,true,"image-cache permission");
            refused(rows.get(CACHE+"test.tmp"),root,NONE,NOW,false,"temp-cache permission");

            Junk.Item log=rows.get("logs/test.log");
            Files.setLastModifiedTime(log.file.toPath(),FileTime.fromMillis(log.modified+DAY));
            refused(log,root,ALLOW,NOW,false,"mtime even when still old");

            Junk.Item part=rows.get("Download/file.part");
            Files.write(part.file.toPath(),new byte[]{9,9,9});
            Files.setLastModifiedTime(part.file.toPath(),FileTime.fromMillis(part.modified));
            refused(part,root,ALLOW,NOW,false,"different length with unchanged mtime");

            Junk.Item apk=rows.get(APK);
            Files.write(apk.file.toPath(),SAMPLE);
            Files.setLastModifiedTime(apk.file.toPath(),FileTime.fromMillis(apk.modified));
            refused(apk,root,ALLOW,NOW,false,"invalid APK header with matching size and mtime");
        }
    }

    public static void main(String[] args) throws Exception {
        classification();
        revalidation();
        System.out.println(checks+" junk checks passed");
    }
}
