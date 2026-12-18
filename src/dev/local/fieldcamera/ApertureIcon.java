package dev.local.fieldcamera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.animation.DecelerateInterpolator;

/** Interpolate the same vector outlines used for the Chroma mark. */
final class ApertureIcon extends Drawable {
    private final Drawable inactive;
    private final Shader[] leaves=new Shader[4];
    private final float[] arcs,closed,opened;
    private final RectF rim;
    private final int size,centerX,centerY,paper;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path blade=new Path();
    private int alpha=255;
    private boolean active;
    private float amount,target;
    private ValueAnimator animation;

    private static float[] coordinates(Resources res,int id){
        int[] values=res.getIntArray(id);
        float[] points=new float[values.length];
        for(int i=0;i<points.length;i++)points[i]=values[i]/1000f;
        return points;
    }
    ApertureIcon(Context ctx){
        Resources res=ctx.getResources();
        inactive=ctx.getDrawable(R.drawable.iris_rest);
        inactive.setBounds(0,0,1024,1024);
        paper=ctx.getColor(R.color.iris_paper);
        centerX=res.getInteger(R.integer.iris_center_x);
        centerY=res.getInteger(R.integer.iris_center_y);
        rim=new RectF(centerX-424,centerY-424,centerX+424,centerY+424);
        arcs=coordinates(res,R.array.iris_arcs);
        closed=coordinates(res,R.array.iris_closed);
        opened=coordinates(res,R.array.iris_open);
        int[] colors=res.getIntArray(R.array.iris_blades);
        float[] g=coordinates(res,R.array.iris_gradients);
        for(int i=0;i<leaves.length;i++){
            int j=4*i,k=3*i;
            leaves[i]=new LinearGradient(g[j],g[j+1],g[j+2],g[j+3],
                    new int[]{colors[k],colors[k+1],colors[k+2]},null,Shader.TileMode.CLAMP);
        }
        size=Math.round(37*res.getDisplayMetrics().density);setBounds(0,0,size,size);
    }
    void state(boolean on,int strength,boolean animate){
        float next=on && strength>=0?Math.min(1f,strength/100f):0;
        if(active==on && next==target)return;
        active=on;target=next;if(animation!=null)animation.cancel();
        if(animate && next!=amount){
            animation=ValueAnimator.ofFloat(amount,next);animation.setDuration(115);
            animation.setInterpolator(new DecelerateInterpolator());
            animation.addUpdateListener(a->{amount=(float)a.getAnimatedValue();invalidateSelf();});animation.start();
        }else{amount=next;invalidateSelf();}
    }
    private float p(int i){return closed[i]+(opened[i]-closed[i])*amount;}
    @Override public void draw(Canvas c){
        Rect b=getBounds();if(b.isEmpty())return;
        c.save();c.translate(b.left,b.top);c.scale(b.width()/1024f,b.height()/1024f);
        if(!active){inactive.draw(c);c.restore();return;}
        paint.setShader(null);paint.setColor(paper);paint.setAlpha(alpha);c.drawCircle(512,512,492,paint);
        for(int i=0;i<leaves.length;i++){
            // Each fixed outer arc joins two cubic edges and a curved inner facet.
            int j=i*14;
            blade.rewind();blade.arcTo(rim,arcs[2*i],arcs[2*i+1],true);
            blade.cubicTo(p(j),p(j+1),p(j+2),p(j+3),p(j+4),p(j+5));
            blade.quadTo(p(j+6),p(j+7),p(j+8),p(j+9));
            double start=Math.toRadians(arcs[2*i]);
            blade.cubicTo(p(j+10),p(j+11),p(j+12),p(j+13),
                    centerX+424*(float)Math.cos(start),centerY+424*(float)Math.sin(start));
            blade.close();
            paint.setShader(leaves[i]);c.drawPath(blade,paint);
        }
        c.restore();
    }
    @Override public int getIntrinsicWidth(){return size;}
    @Override public int getIntrinsicHeight(){return size;}
    @Override public void setAlpha(int a){if(a!=alpha){alpha=a;inactive.setAlpha(a);invalidateSelf();}}
    @Override public void setColorFilter(ColorFilter f){inactive.setColorFilter(f);paint.setColorFilter(f);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
