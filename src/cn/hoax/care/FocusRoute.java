package cn.hoax.care;

/** Focus graph for the dashboard. ListView still handles scrolling and recycling. */
final class FocusRoute {
    static final int REFRESH=0, QUICK=1, EXIT=2, RAM=3, DISK=4, TAB=5, FILTER=8,
            LIST=9, CANCEL=10, REVIEW=11, ABOUT=12, COUNT=13;
    static final int LEFT=0, RIGHT=1, UP=2, DOWN=3;
    static final int NATIVE_SCROLL=-1, CONTEXT=-2;

    static int next(int node,int direction,int tab,boolean wide,boolean filtering,
                    boolean selected,int index,int rows) {
        int active=TAB+tab;
        int below=filtering?FILTER:rows>0?LIST:active;
        switch(node) {
            case ABOUT:
                if(direction==RIGHT)return REFRESH;
                if(direction==DOWN)return RAM;
                break;
            case REFRESH:case QUICK:case EXIT:
                if(direction==LEFT && node==REFRESH)return ABOUT;
                if(direction==LEFT && node>REFRESH)return selected?REFRESH:node-1;
                if(direction==RIGHT && node<EXIT)return selected?EXIT:node+1;
                if(direction==DOWN)return wide?active:RAM;
                break;
            case RAM:case DISK:
                if(wide){
                    if(direction==RIGHT)return active;
                    if(direction==UP)return node==RAM?REFRESH:RAM;
                    if(direction==DOWN)return DISK;
                }else{
                    if(direction==RIGHT)return DISK;
                    if(direction==LEFT)return RAM;
                    if(direction==UP)return REFRESH;
                    if(direction==DOWN)return active;
                }
                break;
            case TAB:case TAB+1:case TAB+2:
                if(direction==LEFT)return node>TAB?node-1:wide?RAM:node;
                if(direction==RIGHT)return Math.min(TAB+2,node+1);
                if(direction==UP)return !wide?(node==TAB?RAM:DISK):
                        node==TAB?REFRESH:node==TAB+1&&!selected?QUICK:EXIT;
                if(direction==DOWN)return rows>0?below:node;
                break;
            case FILTER:
                if(direction==UP||direction==LEFT)return active;
                if(direction==DOWN&&rows>0)return LIST;
                break;
            case LIST:
                if(direction==UP)return index>0?NATIVE_SCROLL:filtering?FILTER:active;
                if(direction==DOWN)return index+1<rows?NATIVE_SCROLL:selected?REVIEW:LIST;
                if(direction==LEFT)return active;
                if(direction==RIGHT)return selected?REVIEW:CONTEXT;
                break;
            case CANCEL:case REVIEW:
                if(direction==UP)return rows>0?LIST:active;
                if(direction==LEFT)return CANCEL;
                if(direction==RIGHT)return REVIEW;
                break;
            default:return active;
        }
        return node;
    }
}
