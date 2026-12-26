package cn.hoax.care;

/** A deliberate horizontal drag, never a flick or a vertical scroll. */
final class TaskSwipe {
    private int direction;
    private float originX, originY, threshold;
    private int slop;
    boolean active;
    float distance;

    void start(float x,float y,int width,int slopPx,float density) {
        reset();
        active=width>0;
        originX=x;
        originY=y;
        slop=slopPx;
        threshold=Math.min(width*.46f,Math.max(68*density,Math.min(width*.34f,144*density)));
    }

    boolean move(float x,float y) {
        if (!active) return false;
        float dx=x-originX,dy=y-originY;
        if (direction==0) {
            if (Math.max(Math.abs(dx),Math.abs(dy))<=slop) return false;
            if (Math.abs(dx)<1.55f*Math.abs(dy)) {
                reset();
                return false;
            }
            direction=dx>0?1:-1;
        }
        // The pointer must stay on the original side of the row and avoid a diagonal release.
        distance=direction*dx>0 ? dx : 0;
        eligible=Math.abs(distance)>=threshold && Math.abs(distance)>1.4f*Math.abs(dy);
        return true;
    }

    private boolean eligible;
    boolean dragging() { return active && direction!=0; }
    boolean ready() { return dragging() && eligible; }
    void reset() {
        active=eligible=false;
        distance=0;
        direction=0;
    }
}
