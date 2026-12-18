package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** Coordinates are normalized to the displayed preview surface before the composition crop. */
final class TrackingOverlay extends View {
    private final View preview;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path corners=new Path();
    private final RectF box=new RectF(),start=new RectF(),shown=new RectF();
    private final float density;
    private RectF[] faces;
    private RectF subject;
    private boolean automatic;
    private long moved;
    private final Runnable expireFaces=()->faces(null);
    TrackingOverlay(Context c,View preview){
        super(c);this.preview=preview;density=getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);
    }
    void faces(RectF[] value){
        removeCallbacks(expireFaces);
        if(value==null && faces==null)return;
        faces=value;if(value!=null && value.length>0)postDelayed(expireFaces,550);invalidate();
    }
    void subject(RectF value){automatic=false;subject=value;invalidate();}
    void automatic(RectF value){
        if(automatic && value.equals(subject))return;
        // Keep the transition short and independent from camera request timing.
        if(!automatic){shown.set(value);moved=0;}
        else moved=SystemClock.uptimeMillis();
        start.set(shown);automatic=true;subject=value;invalidate();
    }
    @Override protected void onDraw(Canvas c){
        if(automatic && subject!=null){
            float t=Math.min(1f,(SystemClock.uptimeMillis()-moved)/75f);
            float a=1-t;
            shown.set(start.left*a+subject.left*t,start.top*a+subject.top*t,
                    start.right*a+subject.right*t,start.bottom*a+subject.bottom*t);
            draw(c,shown,Color.WHITE,16);
            if(t<1f)postInvalidateOnAnimation();
        }else if(subject!=null)draw(c,subject,0xffecc78d,12);
        else if(faces!=null)for(RectF face:faces)draw(c,face,0xf5ffffff,12);
    }
    private void draw(Canvas c,RectF r,int color,int length){
        int w=preview.getWidth(),h=preview.getHeight(),left=preview.getLeft(),top=preview.getTop();
        box.set(left+r.left*w,top+r.top*h,left+r.right*w,top+r.bottom*h);
        float inset=density*2;
        if(!box.intersect(inset,inset,getWidth()-inset,getHeight()-inset))return;
        float d=Math.min(length*density,Math.min(box.width(),box.height())*.32f);
        float radius=Math.min(7*density,d*.62f);
        corners.rewind();
        for(int sx=0;sx<2;sx++)for(int sy=0;sy<2;sy++){
            float x=sx==0?box.left:box.right,y=sy==0?box.top:box.bottom;
            int dx=sx==0?1:-1,dy=sy==0?1:-1;
            corners.moveTo(x+dx*d,y);corners.lineTo(x+dx*radius,y);
            corners.quadTo(x,y,x,y+dy*radius);corners.lineTo(x,y+dy*d);
        }
        pen.setColor(0x65000000);pen.setStrokeWidth(2.7f*density);c.drawPath(corners,pen);
        pen.setColor(color);pen.setStrokeWidth(1.55f*density);c.drawPath(corners,pen);
    }
}
