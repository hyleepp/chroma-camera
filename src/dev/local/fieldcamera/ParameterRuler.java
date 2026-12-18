package dev.local.fieldcamera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;

/** A strip of engraved stops that moves under a stationary index. Distances are in dp. */
final class ParameterRuler extends View {
    static final class Stop {
        final long value;
        final String text,caption;
        final float at;
        final Drawable icon;
        final String description;
        Stop(long value,String text,String caption,float at,Drawable icon,String description){
            this.value=value;this.text=text;this.caption=caption;this.at=at;this.icon=icon;this.description=description;
        }
    }
    static final class Scale {
        final ArrayList<Stop> stops=new ArrayList<>();
        void add(long value,String text,String caption,float gap){
            add(value,text,caption,gap,null,text);
        }
        void add(long value,String text,String caption,float gap,Drawable icon,String description){
            float at=stops.isEmpty()?0:stops.get(stops.size()-1).at+gap;
            stops.add(new Stop(value,text,caption,at,icon,description));
        }
        int nearest(float position){
            int lo=0,hi=stops.size()-1;
            while(lo<hi){
                int m=(lo+hi)/2;
                if(position>(stops.get(m).at+stops.get(m+1).at)*.5f)lo=m+1;else hi=m;
            }
            return lo;
        }
        int indexOf(long value){
            int best=0;
            for(int i=0;i<stops.size();i++){
                long candidate=stops.get(i).value;
                if(candidate==value)return i;
                if(Math.abs(candidate-value)<Math.abs(stops.get(best).value-value))best=i;
            }
            return best;
        }
    }
    interface Listener {
        void point(Stop stop);
        void apply(Stop stop,boolean released);
        void sync();
    }
    private static final int INK=CameraStyle.SILVER,MUTED=CameraStyle.MUTE,GOLD=CameraStyle.AMBER;
    private final Listener listener;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density,fontScale;
    private final Typeface digits,words;
    private final int slop;
    private Scale scale;
    private float position,lastX,downX;
    private int index,pointer=-1,lastSent=-1;
    private boolean dragging,vertical;
    private long submitted;
    private ValueAnimator settling;
    private final Runnable report=this::sendMove;

    ParameterRuler(Context ctx,Listener listener){
        super(ctx);this.listener=listener;
        density=getResources().getDisplayMetrics().density;
        fontScale=getResources().getDisplayMetrics().scaledDensity;
        digits=getResources().getFont(R.font.lens_scale);words=getResources().getFont(R.font.interface_text);
        slop=ViewConfiguration.get(ctx).getScaledTouchSlop();setFocusable(true);setClickable(true);
    }
    void vertical(boolean enabled){
        if(vertical==enabled)return;
        vertical=enabled;pointer=-1;removeCallbacks(report);stopAnimation();
        if(scale!=null)listener.sync();
        invalidate();
    }
    private float axis(MotionEvent event,int p){return vertical?getHeight()-event.getY(p):event.getX(p);}
    private int length(){return vertical?getHeight():getWidth();}
    boolean held(){return pointer!=-1;}
    void bind(Scale model,long value){
        clear();scale=model;
        if(!model.stops.isEmpty()){
            index=model.indexOf(value);position=current().at;setStateDescription(current().description);
        }
    }
    void clear(){
        pointer=-1;removeCallbacks(report);stopAnimation();scale=null;lastSent=-1;invalidate();
    }
    private void stopAnimation(){if(settling!=null){settling.cancel();settling=null;}}
    void syncValue(long value){
        if(scale==null||scale.stops.isEmpty()||held())return;
        int next=current().value==value?index:scale.indexOf(value);
        if(next==index && (settling!=null && settling.isRunning() || position==current().at))return;
        stopAnimation();index=next;position=current().at;setStateDescription(current().description);invalidate();
    }
    private Stop current(){return scale.stops.get(index);}
    private void move(float next){
        position=Math.max(0,Math.min(scale.stops.get(scale.stops.size()-1).at,next));
        int target=scale.nearest(position);
        if(target!=index){
            index=target;setStateDescription(current().description);listener.point(current());
            removeCallbacks(report);
            long delay=48-(SystemClock.uptimeMillis()-submitted);
            if(delay<=0)sendMove();else postDelayed(report,delay);
        }
        invalidate();
    }
    private void sendMove(){
        if(!held()||scale==null||lastSent==index)return;
        lastSent=index;submitted=SystemClock.uptimeMillis();listener.apply(current(),false);
    }
    private void finishAt(int target){
        removeCallbacks(report);stopAnimation();
        Scale model=scale;index=target;Stop targetStop=current();
        listener.point(targetStop);setStateDescription(targetStop.description);
        // Keep the gesture authoritative through synchronous Camera2/UI callbacks.
        listener.apply(targetStop,true);pointer=-1;
        if(scale!=model)return;
        if(Math.abs(position-targetStop.at)>.1f){
            settling=ValueAnimator.ofFloat(position,targetStop.at);settling.setDuration(100);
            settling.addUpdateListener(a->{position=(Float)a.getAnimatedValue();invalidate();});settling.start();
        }else position=targetStop.at;
        listener.sync();invalidate();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(!isEnabled()||scale==null||scale.stops.isEmpty())return false;
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                stopAnimation();removeCallbacks(report);pointer=e.getPointerId(0);lastX=downX=axis(e,0);dragging=false;
                lastSent=index;submitted=0;
                getParent().requestDisallowInterceptTouchEvent(true);return true;
            case MotionEvent.ACTION_POINTER_UP:
                if(e.getPointerId(e.getActionIndex())==pointer){
                    int other=e.getActionIndex()==0?1:0;pointer=e.getPointerId(other);lastX=downX=axis(e,other);dragging=true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                int p=e.findPointerIndex(pointer);if(p<0)return false;
                float x=axis(e,p);
                if(!dragging && Math.abs(x-downX)>slop)dragging=true;
                if(dragging){move(position+(lastX-x)/density);lastX=x;}
                if(e.getActionMasked()==MotionEvent.ACTION_UP && scale!=null){
                    int target=dragging?index:scale.nearest(position+(x-length()*.5f)/density);
                    if(!dragging)performClick();
                    finishAt(target);getParent().requestDisallowInterceptTouchEvent(false);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pointer=-1;removeCallbacks(report);listener.sync();return true;
            default:return true;
        }
    }
    @Override public boolean performClick(){super.performClick();return true;}
    private boolean selectIndex(int next){
        if(!isEnabled()||scale==null||next<0||next>=scale.stops.size())return false;
        finishAt(next);return true;
    }
    @Override public boolean onKeyDown(int key,KeyEvent e){
        if(key==(vertical?KeyEvent.KEYCODE_DPAD_DOWN:KeyEvent.KEYCODE_DPAD_LEFT))return selectIndex(index-1);
        if(key==(vertical?KeyEvent.KEYCODE_DPAD_UP:KeyEvent.KEYCODE_DPAD_RIGHT))return selectIndex(index+1);
        return super.onKeyDown(key,e);
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
        super.onInitializeAccessibilityNodeInfo(info);
        if(scale==null||scale.stops.isEmpty())return;
        int max=scale.stops.size()-1;
        info.setClassName("android.widget.SeekBar");info.setScrollable(max>0);
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,0,max,index));
        if(index>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if(index<max)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
    }
    @Override public boolean performAccessibilityAction(int action,Bundle args){
        if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)return selectIndex(index+1);
        if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)return selectIndex(index-1);
        if(action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId() && args!=null &&
                args.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)){
            return selectIndex(Math.round(args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)));
        }
        return super.performAccessibilityAction(action,args);
    }
    @Override protected void onDraw(Canvas canvas){
        if(scale==null||scale.stops.isEmpty())return;
        canvas.save();
        if(vertical){canvas.translate(0,getHeight());canvas.rotate(-90);}
        float cx=length()*.5f,cy=(vertical?getWidth():getHeight())*.5f;
        float half=Math.min(22*density,cy-density),bottom=cy+half;
        float font=Math.min(13*fontScale,half*.79f);
        pen.setTextAlign(Paint.Align.CENTER);pen.setTextSize(font);
        int first=Math.max(0,scale.nearest(position-cx/density-55)-1);
        float rightEdge=-Float.MAX_VALUE;
        for(int i=first;i<scale.stops.size();i++){
            Stop stop=scale.stops.get(i);float x=cx+(stop.at-position)*density;
            if(x>length()+52*density)break;
            boolean major=stop.caption!=null;
            pen.setColor(i==index?GOLD:major?INK:MUTED);
            pen.setStrokeWidth((major?1.25f:1)*density);
            canvas.drawLine(x,bottom-(major?10:5)*density,x,bottom,pen);
            if(i+1<scale.stops.size()){
                float gap=scale.stops.get(i+1).at-stop.at;
                int divisions=(int)(gap/10);
                pen.setStrokeWidth(density);pen.setColor(MUTED);
                for(int k=1;k<divisions;k++){
                    float sub=x+gap*density*k/divisions;
                    canvas.drawLine(sub,bottom-3*density,sub,bottom,pen);
                }
            }
            if(major){
                pen.setTypeface(Character.isIdeographic(stop.caption.codePointAt(0))?words:digits);
                float width=pen.measureText(stop.caption);
                float iconSize=stop.icon==null?0:Math.min(14*density,font*1.12f);
                float iconSpace=iconSize==0 || vertical?0:iconSize+3*density;
                float along=vertical?font+iconSize:width+iconSpace;
                if(x-along/2>rightEdge){
                    pen.setColor(i==index?GOLD:INK);
                    float mid=cy-(vertical?2:3)*density;canvas.save();
                    if(vertical){
                        canvas.rotate(90,x,mid);
                        float lane=2*half-19*density;
                        pen.setTextScaleX(Math.max(.5f,Math.min(1,lane/Math.max(1,width))));
                    }
                    if(stop.icon!=null){
                        canvas.save();
                        if(vertical)canvas.translate(x-iconSize/2,mid-font/2-iconSize-2*density);
                        else canvas.translate(x-(pen.measureText(stop.caption)+iconSpace)/2,mid-iconSize/2);
                        canvas.scale(iconSize/24,iconSize/24);stop.icon.draw(canvas);canvas.restore();
                    }
                    canvas.drawText(stop.caption,x+iconSpace/2,mid-(pen.ascent()+pen.descent())/2,pen);
                    pen.setTextScaleX(1);canvas.restore();
                    rightEdge=x+along/2+5*density;
                }
            }
        }
        pen.setColor(CameraStyle.INDEX);pen.setStrokeWidth(2*density);
        canvas.drawLine(cx,cy-half,cx,cy-half+6*density,pen);canvas.restore();
    }
}
