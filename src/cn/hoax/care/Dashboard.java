package cn.hoax.care;

import java.util.HashSet;

/** Dimensions in available dp. Fresh selections are intentional after rotation or page changes. */
final class Dashboard {
    final boolean landscape, compact, hideHintOnSelection;
    final int inset, railWidth, metricsHeight, tabsHeight, hintHeight, actionsHeight, headerHeight;

    // Some 1080p TV boxes report mdpi. Keep a remote-friendly number of rows at a distance.
    static float viewingScale(boolean tv,int width,int height) {
        return tv?Math.max(1f,Math.min(width/940f,height/530f)):1f;
    }

    Dashboard(int width, int height) {
        landscape=width>height;
        compact=height<385 || width<340;
        hideHintOnSelection=landscape ? height<264 : height<338;
        inset=compact ? 9 : width>=760 ? 22 : 15;
        railWidth=Math.max(88,Math.min(338,Math.round(width*(width>680?.32f:.295f))));
        metricsHeight=height<360 && !landscape ? 67 : Math.min(180,Math.max(84,Math.round(height*.218f)));
        tabsHeight=compact?42:49;
        hintHeight=compact?27:35;
        actionsHeight=compact?47:54;
        headerHeight=compact?48:59;
    }

    static final class Picker<T> {
        final HashSet<T> selected=new HashSet<T>();

        boolean toggle(T row, boolean protectedRow) {
            if (protectedRow) return false;
            if (!selected.remove(row)) selected.add(row);
            return true;
        }

        void reset() { selected.clear(); }
    }
}
