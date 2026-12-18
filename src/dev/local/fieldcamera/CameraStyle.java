package dev.local.fieldcamera;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.Gravity;
import android.view.View;
import android.widget.Switch;
import android.widget.TextView;

/** Finishes and markings shared by the body controls and the proof sheet. */
final class CameraStyle {
    static final int BLACK=0xff000000, GRAPHITE=0xff141517, SILVER=0xfff6f6f4,
            MUTE=0xffaeafaf, INDEX=0xffff5143, AMBER=0xfff2c890, RULE=0xff34373a;
    static final int BLACK_KEY=0xff111315, FRAME=0xff24272b;
    private CameraStyle(){}
    private static int px(Context c,float value){return Math.round(value*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable finish(Context c,int radius,int stroke,int... colors){
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors);
        d.setCornerRadius(px(c,radius));
        if(stroke!=0)d.setStroke(Math.max(1,px(c,.65f)),stroke);
        return d;
    }
    static RippleDrawable ripple(Drawable face){
        return new RippleDrawable(ColorStateList.valueOf(0x28ffffff),face,null);
    }
    private static GradientDrawable shape(Context c,int radius,int stroke,int fill){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(px(c,radius));
        if(stroke!=0)d.setStroke(Math.max(1,px(c,.8f)),stroke);
        return d;
    }
    // Keep the touch area independent from the smaller visible key.
    private static Drawable surface(View v,boolean dark,Drawable normal,Drawable active,int x,int y,int radius){
        Context c=v.getContext();
        StateListDrawable state=new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_focused},shape(c,radius,dark?AMBER:INDEX,dark?0xff383332:0xfff3e8df));
        if(active!=null)state.addState(new int[]{android.R.attr.state_selected},active);
        state.addState(new int[0],normal);
        RippleDrawable ripple=new RippleDrawable(ColorStateList.valueOf(dark?0x30ffffff:0x1c201b18),state,shape(c,radius,0,Color.WHITE));
        return new InsetDrawable(ripple,px(c,x),px(c,y),px(c,x),px(c,y));
    }
    static Drawable quiet(View v,boolean dark){
        return surface(v,dark,new ColorDrawable(0),null,1,2,8);
    }
    static Drawable frameRatio(View v){
        Context c=v.getContext();
        GradientDrawable border=shape(c,4,0xff949598,0);
        border.setSize(px(c,41),px(c,23));
        LayerDrawable bg=new LayerDrawable(new Drawable[]{quiet(v,true),border});
        bg.setLayerGravity(1,Gravity.CENTER);return bg;
    }
    /** Match the meter needle to exposure compensation, including one-third steps. */
    static final class Meter extends Drawable {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private float ev;
        Meter(Context c){setBounds(0,0,px(c,42),px(c,21));}
        void setEv(float value){
            if(value!=ev){ev=value;invalidateSelf();}
        }
        @Override public void draw(Canvas c){
            Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/42f,b.height()/21f);
            pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);
            c.save();c.rotate(-63,21,20);
            for(int i=-9;i<=9;i++){
                pen.setColor(i%3==0?SILVER:0xff93969c);pen.setStrokeWidth(i%3==0?1.25f:.85f);
                c.drawLine(21,1,21,i%3==0?4.5f:2.5f,pen);c.rotate(7,21,20);
            }
            c.restore();c.save();c.rotate(Math.max(-63f,Math.min(63f,21*ev)),21,20);
            pen.setColor(INDEX);pen.setStrokeWidth(1.65f);c.drawLine(21,6.8f,21,18.5f,pen);
            c.restore();pen.setStyle(Paint.Style.FILL);c.drawCircle(21,18.5f,2,pen);
            pen.setColor(SILVER);pen.setStrokeWidth(1.2f);
            c.drawLine(3,17,7,17,pen);c.drawLine(35,17,39,17,pen);c.drawLine(37,15,37,19,pen);
            c.restore();
        }
        @Override public void setAlpha(int alpha){pen.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter cf){pen.setColorFilter(cf);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    static Drawable bodyKey(View v,int x,int y,int radius){
        Context c=v.getContext();
        return surface(v,true,shape(c,radius,0xff393a3d,0xff1a1b1d),
                shape(c,radius,0xff934438,0xff2d1b19),x,y,radius);
    }
    static Drawable mode(View v,boolean side){
        Context c=v.getContext();
        return surface(v,true,new ColorDrawable(0),shape(c,5,0xff5b3734,0xff2a1918),
                side?2:1,side?5:6,7);
    }
    static Drawable primary(View v,int insetY){
        Context c=v.getContext();
        return surface(v,false,finish(c,10,0xffe8e6e1,0xfffcfbf7,0xffe7e6e1),null,0,insetY,10);
    }
    static Drawable outline(View v,int insetY){
        Context c=v.getContext();
        return surface(v,true,shape(c,8,0xff414449,GRAPHITE),shape(c,8,0xff8f5147,0xff2f1f1e),0,insetY,8);
    }
    static Drawable segment(View v){
        Context c=v.getContext();
        return surface(v,true,new ColorDrawable(0),shape(c,6,0xff55575b,0xff33353a),2,4,6);
    }
    static void left(TextView v,CameraGlyph.Symbol symbol,int size,int gap,int ink){
        Context c=v.getContext();
        v.setCompoundDrawables(new CameraGlyph(c,symbol,size,ink),null,null,null);
        v.setCompoundDrawablePadding(px(c,gap));
    }
    static void above(TextView v,CameraGlyph.Symbol symbol,int size,int gap,int ink){
        Context c=v.getContext();
        v.setCompoundDrawables(null,new CameraGlyph(c,symbol,size,ink),null,null);
        v.setCompoundDrawablePadding(px(c,gap));
    }
    static void tab(TextView v,boolean selected){
        Context c=v.getContext();
        v.setSelected(selected);v.setTextColor(selected?SILVER:MUTE);
        GradientDrawable index=new GradientDrawable();
        index.setColor(selected?INDEX:Color.TRANSPARENT);index.setCornerRadius(px(c,1));
        index.setSize(px(c,18),px(c,2));
        LayerDrawable bg=new LayerDrawable(new Drawable[]{quiet(v,true),index});
        bg.setLayerGravity(1,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        v.setBackground(bg);
    }
    static void compare(TextView v,boolean original){
        if(v.isSelected()!=original || v.getCompoundDrawables()[0]==null){
            v.setSelected(original);v.setTextColor(original?INDEX:SILVER);
            left(v,CameraGlyph.Symbol.COMPARE,17,5,original?INDEX:SILVER);
        }
    }
    static void toggle(Switch sw,boolean dark){
        Context c=sw.getContext();
        int[][] states={{android.R.attr.state_checked},{}};
        // Center the smaller cap in a full-size thumb. Switch cancels drawable padding when sliding.
        GradientDrawable rail=new GradientDrawable();rail.setCornerRadius(px(c,12));
        rail.setSize(px(c,44),px(c,22));
        rail.setColor(new ColorStateList(states,new int[]{dark?0xffe54a39:0xffa43e31,dark?0xff484d53:0xffb9b8b1}));
        GradientDrawable cap=finish(c,10,0x30000000,0xffffffff,0xffedece7);
        cap.setSize(px(c,17),px(c,17));
        GradientDrawable footprint=new GradientDrawable();
        footprint.setColor(Color.TRANSPARENT);footprint.setSize(px(c,22),px(c,22));
        LayerDrawable knob=new LayerDrawable(new Drawable[]{footprint,cap});
        knob.setLayerGravity(1,Gravity.CENTER);
        sw.setThumbTintList(null);sw.setTrackTintList(null);sw.setShowText(false);
        sw.setTrackDrawable(rail);sw.setThumbDrawable(knob);
        sw.setSwitchMinWidth(px(c,44));sw.setSplitTrack(false);
        sw.setBackground(quiet(sw,dark));sw.setTypeface(c.getResources().getFont(R.font.interface_text));
    }
    /** A discrete focal stop. Engraved subdivisions are decorative, never drag targets. */
    static final class Engraving extends Drawable {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private final boolean vertical;
        private boolean selected,focused;
        Engraving(Context c,boolean vertical){d=c.getResources().getDisplayMetrics().density;this.vertical=vertical;}
        @Override public boolean isStateful(){return true;}
        @Override protected boolean onStateChange(int[] state){
            boolean on=false,focus=false;
            for(int value:state){
                if(value==android.R.attr.state_selected)on=true;
                if(value==android.R.attr.state_focused)focus=true;
            }
            if(on==selected&&focus==focused)return false;
            selected=on;focused=focus;invalidateSelf();return true;
        }
        @Override public void draw(Canvas c){
            Rect rect=getBounds();float w=rect.width(),h=rect.height();
            c.save();c.translate(rect.left,rect.top);
            if(vertical){c.translate(0,h);c.rotate(-90);w=rect.height();h=rect.width();}
            if(focused){
                pen.setColor(0x38edc893);c.drawRect(0,0,w,h,pen);
            }
            int side=Math.max(2,Math.round((w/d-4)/10));float step=w/(2*side+1);
            for(int i=-side;i<=side;i++){
                float x=w*.5f+i*step;
                boolean mark=i==0&&selected;
                pen.setColor(mark?INDEX:i==0?SILVER:i%5==0?0xffbfbfc2:0xff797b80);
                pen.setStrokeWidth(mark?2.2f*d:Math.max(1,(i==0?1.05f:.7f)*d));
                c.drawLine(x,d,x,(mark?16:i==0?12:i%5==0?8.5f:5.5f)*d,pen);
            }
            c.restore();
        }
        @Override public void setAlpha(int alpha){pen.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter cf){pen.setColorFilter(cf);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
}
