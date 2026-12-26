package cn.hoax.care;

/** Text displayed for installed packages. Some old apps have no versionName. */
final class AppVersion {
    final String label, detail;

    AppVersion(String name, int code) {
        String clean=name==null ? "" : name.replaceAll("[\\p{Cc}\\p{Cf}]+"," ").trim();
        String build="构建号 "+code;
        label=clean.length()==0 ? build : "版本 "+clean;
        detail=clean.length()==0 ? build : label+"  ·  "+build;
    }
}
