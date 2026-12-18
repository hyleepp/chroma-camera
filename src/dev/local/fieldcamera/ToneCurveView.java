package dev.local.fieldcamera;

import android.graphics.*;
import android.view.*;
import java.util.Arrays;

/** Coordinates are Camera Raw input/output pairs, in the same order as rdf:Seq. */
final class ToneCurveView extends View {
    private final XmpEditorActivity owner;
    private final int ink,channel;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final float d=getResources().getDisplayMetrics().density;
    private final float pad=13*d;
    private int selected=-1;
    private boolean dragging;

    ToneCurveView(XmpEditorActivity owner,int channel,int color){
        super(owner);this.owner=owner;this.channel=channel;ink=color;
        setContentDescription("色调曲线，轻点加点，拖动调整");setClickable(true);setFocusable(true);
    }
    private float[] points(){return owner.draft.knots[channel];}
    private float x(float v){return pad+(getWidth()-2*pad)*v/255f;}
    private float y(float v){return getHeight()-pad-(getHeight()-2*pad)*v/255f;}
    private float value(float v){return Math.max(0,Math.min(255,Math.round(v)));}
    @Override protected void onDraw(Canvas c){
        float[] xy=points();paint.setColor(CameraStyle.GRAPHITE);paint.setStyle(Paint.Style.FILL);
        c.drawRect(x(0),y(255),x(255),y(0),paint);
        paint.setColor(0xff393b3e);paint.setStrokeWidth(1);
        for(int i=0;i<=4;i++){
            float v=255*i/4f;
            c.drawLine(x(0),y(v),x(255),y(v),paint);c.drawLine(x(v),y(0),x(v),y(255),paint);
        }
        paint.setColor(0xff5f6265);paint.setStrokeWidth(d);
        c.drawLine(x(0),y(0),x(255),y(255),paint);
        paint.setColor(ink);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.8f*d);
        path.rewind();path.moveTo(x(0),y(xy[1]));
        for(int i=0;i<xy.length;i+=2)path.lineTo(x(xy[i]),y(xy[i+1]));
        path.lineTo(x(255),y(xy[xy.length-1]));c.drawPath(path,paint);
        for(int i=0;i<xy.length;i+=2){
            float r=(i==selected?6:xy.length>50?2:4.5f)*d;
            paint.setStyle(Paint.Style.FILL);paint.setColor(i==selected?ink:CameraStyle.BLACK);
            c.drawCircle(x(xy[i]),y(xy[i+1]),r,paint);
            paint.setColor(ink);paint.setStyle(Paint.Style.STROKE);
            c.drawCircle(x(xy[i]),y(xy[i+1]),r,paint);
        }
    }
    private void status(){
        float[] pts=points();
        boolean removable=selected>0 && selected<pts.length-2;
        String hint=selected<0?"轻点加点，拖动调整":Math.round(pts[selected])+"  →  "+Math.round(pts[selected+1]);
        owner.curveStatus(hint,removable);setStateDescription(hint);invalidate();
    }
    void removePoint(){
        float[] xy=points();if(selected<=0 || selected>=xy.length-2)return;
        owner.beginGesture();float[] next=Arrays.copyOf(xy,xy.length-2);
        System.arraycopy(xy,selected+2,next,selected,xy.length-selected-2);
        selected=-1;owner.draft.setCurve(channel,next);status();owner.endGesture();
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        float u=event.getX(),v=event.getY();
        float sx=value((u-pad)*255/(getWidth()-2*pad)),sy=value((getHeight()-pad-v)*255/(getHeight()-2*pad));
        float[] xy=points();
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                selected=-1;double near=21*d;
                for(int i=0;i<xy.length;i+=2){
                    double dist=Math.hypot(u-x(xy[i]),v-y(xy[i+1]));
                    if(dist<near){selected=i;near=dist;}
                }
                owner.beginGesture();dragging=true;
                getParent().requestDisallowInterceptTouchEvent(true);
                if(selected<0){
                    int i=0;while(i<xy.length && xy[i]<sx)i+=2;
                    if(i<xy.length && xy[i]==sx)selected=i;
                    else if(xy.length<514){
                        float[] next=Arrays.copyOf(xy,xy.length+2);
                        System.arraycopy(xy,i,next,i+2,xy.length-i);
                        selected=i;next[i]=sx;next[i+1]=sy;
                        owner.draft.setCurve(channel,next);owner.changed();
                    }
                }
                status();return true;
            case MotionEvent.ACTION_MOVE:
                if(selected>=0 && dragging){
                    if(selected>0 && selected<xy.length-2 && xy[selected+2]-xy[selected-2]>=2)
                        xy[selected]=Math.max(xy[selected-2]+1,Math.min(xy[selected+2]-1,sx));
                    xy[selected+1]=sy;owner.draft.setCurve(channel,xy);
                    status();owner.changed();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if(dragging){dragging=false;owner.endGesture();}
                if(event.getActionMasked()==MotionEvent.ACTION_UP)performClick();
                return true;
        }
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
