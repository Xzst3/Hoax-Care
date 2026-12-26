package cn.hoax.care;

import android.app.Dialog;
import android.content.DialogInterface;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import java.util.ArrayList;

/** Menus are vertical. Safety prompts keep both buttons fixed while the body scrolls. */
final class RemoteDialog implements DialogInterface.OnKeyListener {
    private final ArrayList<View> buttons=new ArrayList<View>();
    private final ScrollView body;
    private int armed=-1,device;
    private View pressed;

    static boolean ok(int code){
        return code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER ||
                code==KeyEvent.KEYCODE_NUMPAD_ENTER || code==KeyEvent.KEYCODE_BUTTON_A ||
                code==KeyEvent.KEYCODE_SPACE;
    }

    static boolean arrow(int code){
        return code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_RIGHT ||
                code==KeyEvent.KEYCODE_DPAD_UP || code==KeyEvent.KEYCODE_DPAD_DOWN;
    }

    RemoteDialog(Dialog dialog,ViewGroup choices,ScrollView body,boolean remote){
        this.body=body;
        for(int i=0;i<choices.getChildCount();i++){
            View button=choices.getChildAt(i);
            if(button.isClickable()&&button.isEnabled())buttons.add(button);
        }
        if(buttons.isEmpty())return;
        dialog.setOnKeyListener(this);
        if(remote)buttons.get(0).requestFocusFromTouch();
        else buttons.get(0).requestFocus();
    }
    private void clear(){
        if(pressed!=null)pressed.setPressed(false);
        pressed=null;
        armed=-1;
    }
    @Override public boolean onKey(DialogInterface dialog,int code,KeyEvent e){
        int index=-1;
        for(int i=0;i<buttons.size();i++)if(buttons.get(i).hasFocus()){index=i;break;}
        if(arrow(code)){
            if(e.getAction()!=KeyEvent.ACTION_DOWN)return true;
            clear();
            if(index<0){buttons.get(0).requestFocusFromTouch();return true;}
            if(body!=null&&(code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN)){
                int dy=Math.max(1,body.getHeight()/2);
                body.scrollBy(0,code==KeyEvent.KEYCODE_DPAD_UP?-dy:dy);
                return true;
            }
            int delta=code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_UP?-1:1;
            int next=Math.max(0,Math.min(buttons.size()-1,index+delta));
            View view=buttons.get(next);
            view.requestFocusFromTouch();
            if(body==null){
                android.graphics.Rect bounds=new android.graphics.Rect();
                view.getDrawingRect(bounds);
                view.requestRectangleOnScreen(bounds,true);
            }
            return true;
        }
        if(!ok(code))return false;
        if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()==0){
            clear();
            if(index<0){buttons.get(0).requestFocusFromTouch();return true;}
            pressed=buttons.get(index);pressed.setPressed(true);
            armed=code;device=e.getDeviceId();
        }else if(e.getAction()==KeyEvent.ACTION_UP){
            View target=pressed;
            boolean accept=armed==code&&device==e.getDeviceId()&&!e.isCanceled()&&
                    target!=null&&target.hasFocus()&&target.isEnabled();
            clear();
            if(accept)target.performClick();
        }
        return true;
    }
}
