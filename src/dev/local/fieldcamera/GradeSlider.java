package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.widget.SeekBar;

/** Keep Android's touch, keyboard and accessibility behaviour, with a thin calibrated track. */
final class GradeSlider extends SeekBar {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d=getResources().getDisplayMetrics().density;
    private final int[] ramp;
    private final int zero;
    private Shader gradient;

    GradeSlider(Context context,int steps,int zero,int... colors){
        super(context);this.zero=zero;ramp=colors;
        setMax(steps);setPadding(Math.round(10*d),0,Math.round(10*d),0);
        setThumb(null);setBackground(null);setSplitTrack(false);setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setSaveEnabled(false);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(ramp.length>1 && w>getPaddingLeft()+getPaddingRight())
            gradient=new LinearGradient(getPaddingLeft(),0,w-getPaddingRight(),0,ramp,null,Shader.TileMode.CLAMP);
    }
    @Override protected synchronized void onDraw(Canvas c){
        float x=getPaddingLeft(),w=getWidth()-getPaddingRight()-x,y=getHeight()/2f;
        float thumb=x+w*getProgress()/getMax(),origin=x+w*zero/getMax();
        pen.setStrokeCap(Paint.Cap.ROUND);pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(d);pen.setColor(0xff4b4d50);
        for(int i=1;i<20;i++){
            float q=x+w*i/20f;
            float len=(i%5==0?4:2)*d;
            c.drawLine(q,y-len,q,y+len,pen);
        }
        pen.setColor(0xff77797c);pen.setShader(gradient);pen.setStrokeWidth((gradient==null?1.4f:3.5f)*d);
        c.drawLine(x,y,x+w,y,pen);pen.setShader(null);
        if(gradient==null){
            pen.setStrokeWidth(2*d);pen.setColor(CameraStyle.SILVER);c.drawLine(origin,y,thumb,y,pen);
        }
        if(zero>0){pen.setStrokeWidth(1.2f*d);pen.setColor(0xffb8b8b6);c.drawLine(origin,y-5*d,origin,y+5*d,pen);}
        if(isPressed()||isFocused()){
            pen.setStyle(Paint.Style.FILL);pen.setColor(0x36ff715b);c.drawCircle(thumb,y,15*d,pen);
        }
        pen.setStyle(Paint.Style.FILL);pen.setColor(0xfffffefb);c.drawCircle(thumb,y,7*d,pen);
        pen.setStyle(Paint.Style.STROKE);pen.setColor(isPressed()?CameraStyle.INDEX:CameraStyle.BLACK);
        pen.setStrokeWidth(1.6f*d);c.drawCircle(thumb,y,7*d,pen);
    }
}
