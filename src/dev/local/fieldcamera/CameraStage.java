package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.util.Size;

/** A clipped viewport around the native camera surface. The HAL fills a buffer of fixed dimensions. */
final class CameraStage extends FrameLayout {
    final FrameLayout frame;
    final SurfaceView surface;
    final PreviewRateHint rateHint;
    final View touch;
    final TrackingOverlay tracking;
    private int sensorOrientation;
    private float sensorAspect=4f/3;
    final PreviewHistogram histogram;
    final FrameLayout hud;
    private int attitude;
    private final View guides;
    enum Grid {
        OFF("关闭"), THIRDS("九宫格"), GOLDEN("黄金分割"), DIAGONAL("对角线");
        final String label;
        Grid(String label){this.label=label;}
    }
    private Grid grid=Grid.OFF;
    private final TextView mark;
    private int markColor;
    private float targetX,targetY;
    LivePreview live;
    private float full=4f/3, selected=4f/3,extraScale=1f;
    boolean swapped=true;
    CameraStage(Context context){
        super(context);setBackgroundColor(CameraStyle.BLACK);
        frame=new FrameLayout(context);frame.setClipChildren(true);addView(frame,new LayoutParams(1,1,Gravity.CENTER));
        surface=new SurfaceView(context);rateHint=new PreviewRateHint(surface.getHolder());frame.addView(surface,new LayoutParams(-1,-1,Gravity.CENTER));
        guides=new View(context){
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                float w=getWidth(),h=getHeight();
                for(int pass=0;pass<2;pass++){
                    pen.setColor(pass==0?0x17000000:0x55ffffff);
                    pen.setStrokeWidth(pass==0?2:1);
                    if(grid==Grid.DIAGONAL){
                        canvas.drawLine(0,0,w,h,pen);canvas.drawLine(w,0,0,h,pen);
                    }else{
                        float f=grid==Grid.GOLDEN?.381966f:1f/3;
                        canvas.drawLine(w*f,0,w*f,h,pen);canvas.drawLine(w*(1-f),0,w*(1-f),h,pen);
                        canvas.drawLine(0,h*f,w,h*f,pen);canvas.drawLine(0,h*(1-f),w,h*(1-f),pen);
                    }
                }
            }
        };
        guides.setVisibility(GONE);frame.addView(guides,new LayoutParams(-1,-1));
        tracking=new TrackingOverlay(context,surface);frame.addView(tracking,new LayoutParams(-1,-1));
        mark=new TextView(context){
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                float cx=getWidth()/2f, cy=dp(23), radius=dp(19);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(dp(3));pen.setColor(0xa8131514);
                canvas.drawRoundRect(cx-radius,cy-radius,cx+radius,cy+radius,dp(4),dp(4),pen);
                pen.setStrokeWidth(dp(1.5f));pen.setColor(markColor);
                canvas.drawRoundRect(cx-radius,cy-radius,cx+radius,cy+radius,dp(4),dp(4),pen);
                super.onDraw(canvas);
            }
        };
        mark.setTypeface(getResources().getFont(R.font.interface_text));mark.setTextSize(12);mark.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        mark.setPadding(0,dp(45),0,0);mark.setTextColor(0xffffffff);
        mark.setShadowLayer(dp(2),0,1,0xff000000);
        mark.setVisibility(INVISIBLE);frame.addView(mark,new LayoutParams(dp(144),dp(68)));
        touch=new View(context);
        frame.addView(touch,new LayoutParams(-1,-1));
        hud=new FrameLayout(context);frame.addView(hud,new LayoutParams(-1,-1,Gravity.CENTER));
        histogram=new PreviewHistogram(context);
        LayoutParams chart=new LayoutParams(dp(84),dp(34),Gravity.TOP|Gravity.LEFT);
        chart.topMargin=dp(8);chart.leftMargin=dp(8);hud.addView(histogram,chart);
    }
    void attitude(int degrees){
        if(attitude==degrees)return;
        attitude=degrees;hud.setRotation(-degrees);mark.setPivotX(dp(72));mark.setPivotY(dp(23));mark.setRotation(-degrees);hud.requestLayout();
    }
    void aids(Grid selectedGrid,boolean meter,boolean active,boolean lowPower){
        if(grid!=selectedGrid){grid=selectedGrid;guides.invalidate();}
        boolean visible=active && grid!=Grid.OFF;
        guides.setVisibility(visible?VISIBLE:GONE);
        histogram.source(meter && active?(live==null?surface:live):null,lowPower);
    }
    void format(CameraCatalog.Lens lens,Size jpeg,float chosen){
        if(lens!=null)format(lens,lens.preview,jpeg,chosen);
    }
    void format(CameraCatalog.Lens lens,Size p,Size jpeg,float chosen){
        Integer deg=lens.c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION);
        sensorOrientation=deg==null?90:deg;swapped=sensorOrientation%180!=0;
        full=(float)p.getWidth()/p.getHeight();
        float jpegAspect=CameraCatalog.aspect(jpeg);selected=chosen==0?jpegAspect:chosen;
        Rect sensor=lens.c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        float nativeAspect=sensor==null?CameraCatalog.aspect(lens.jpeg):Math.max(sensor.width(),sensor.height())/(float)Math.min(sensor.width(),sensor.height());
        sensorAspect=nativeAspect;
        float previewAspect=CameraCatalog.aspect(p),previewHeight=Math.min(1,nativeAspect/previewAspect);
        float jpegHeight=Math.min(1,nativeAspect/jpegAspect),finalHeight=Math.min(jpegHeight,jpegHeight*jpegAspect/selected);
        extraScale=Math.max(1,Math.min(previewHeight/finalHeight,previewHeight*previewAspect/(finalHeight*selected)));
        requestLayout();
    }
    PointF previewPoint(float x,float y){
        return new PointF((x-surface.getLeft())/Math.max(1,surface.getWidth()),(y-surface.getTop())/Math.max(1,surface.getHeight()));
    }
    PointF sensorPoint(float u,float v){
        float x=u,y=v;
        switch(sensorOrientation){
            case 90:x=v;y=1-u;break;
            case 180:x=1-u;y=1-v;break;
            case 270:x=1-v;y=u;break;
        }
        return new PointF(.5f+(x-.5f)*Math.min(1,full/sensorAspect),.5f+(y-.5f)*Math.min(1,sensorAspect/full));
    }
    private PointF displayPoint(float x,float y){
        x=.5f+(x-.5f)/Math.min(1,full/sensorAspect);
        y=.5f+(y-.5f)/Math.min(1,sensorAspect/full);
        switch(sensorOrientation){
            case 90:return new PointF(1-y,x);
            case 180:return new PointF(1-x,1-y);
            case 270:return new PointF(y,1-x);
            default:return new PointF(x,y);
        }
    }
    RectF displayBox(RectF r){
        PointF a=displayPoint(r.left,r.top),b=displayPoint(r.right,r.bottom);
        RectF out=new RectF(a.x,a.y,b.x,b.y);out.sort();return out;
    }
    boolean inComposition(float u,float v){
        float x=surface.getLeft()+u*surface.getWidth(),y=surface.getTop()+v*surface.getHeight();
        return x>=0 && y>=0 && x<frame.getWidth() && y<frame.getHeight();
    }
    float frameAspect(){return selected;}
    @Override protected void onMeasure(int ws,int hs){
        int w=MeasureSpec.getSize(ws),h=MeasureSpec.getSize(hs);
        // The composition is portrait on this activity. Cover the requested crop inside the stage.
        int fw=Math.max(1,Math.min(w,Math.round(h/selected)));
        int fh=Math.max(1,Math.min(h,Math.round(fw*selected)));
        float previewAspect=swapped?1f/full:full;
        int sw=fw,sh=Math.round(fw/previewAspect);
        if(sh<fh){sh=fh;sw=Math.round(sh*previewAspect);}
        sw=Math.round(sw*extraScale);sh=Math.round(sh*extraScale);
        LayoutParams fp=(LayoutParams)frame.getLayoutParams();fp.width=fw;fp.height=fh;
        LayoutParams hp=(LayoutParams)hud.getLayoutParams();
        boolean sideways=attitude%180!=0;hp.width=sideways?fh:fw;hp.height=sideways?fw:fh;
        LayoutParams sp=(LayoutParams)surface.getLayoutParams();sp.width=sw;sp.height=sh;
        if(live!=null){
            LayoutParams lp=(LayoutParams)live.getLayoutParams();lp.width=sw;lp.height=sh;
        }
        super.onMeasure(ws,hs);
    }
    private int dp(float units){return Math.round(units*getResources().getDisplayMetrics().density);}
    void aim(float x,float y){targetX=x;targetY=y;}
    private final Runnable hideFocus=()->showFocus(CameraEngine.Focus.IDLE);
    void fadeFocus(){postDelayed(hideFocus,1600);}
    void showFocus(CameraEngine.Focus state){
        removeCallbacks(hideFocus);
        if(state==CameraEngine.Focus.IDLE){mark.setVisibility(INVISIBLE);return;}
        mark.setText(state.label);
        markColor=state==CameraEngine.Focus.LOCKED?0xffb2eeb2:
                state==CameraEngine.Focus.SCANNING || state==CameraEngine.Focus.TARGETED?0xffffffff:0xffffc980;
        mark.setTranslationX(targetX-dp(72));mark.setTranslationY(targetY-dp(23));
        mark.setVisibility(VISIBLE);mark.invalidate();
    }
}
