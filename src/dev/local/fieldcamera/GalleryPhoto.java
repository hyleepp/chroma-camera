package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** A page uses upright, normalized image coordinates so a sharper decode or rotation keeps the focal point. */
final class GalleryPhoto extends View {
    static final float MAX_ZOOM=8;
    static final class Preview {
        final Bitmap image;
        final int originalWidth;
        Preview(Bitmap image,int width){this.image=image;originalWidth=width;}
    }
    final long id;
    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF destination=new RectF();
    volatile String previewKey;
    Preview preview;
    GalleryTiles.Tile tile;
    float zoom=1,cx=.5f,cy=.5f;
    boolean failed;
    GalleryPhoto(Context ctx,long id){
        super(ctx);this.id=id;
        if(android.os.Build.VERSION.SDK_INT>=35)setRequestedFrameRate(REQUESTED_FRAME_RATE_CATEGORY_HIGH);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void display(Preview p){preview=p;failed=false;constrain();invalidate();}
    private float fit(){
        return Math.min(getWidth()/(float)preview.image.getWidth(),getHeight()/(float)preview.image.getHeight());
    }
    float widthAtZoom(){return preview==null?0:preview.image.getWidth()*fit()*zoom;}
    float heightAtZoom(){return preview==null?0:preview.image.getHeight()*fit()*zoom;}
    float left(){return getWidth()*.5f-cx*widthAtZoom();}
    float top(){return getHeight()*.5f-cy*heightAtZoom();}
    private static float clamp(float f,float lo,float hi){return Math.max(lo,Math.min(hi,f));}
    void constrain(){
        if(preview==null || getWidth()==0 || getHeight()==0)return;
        float hx=Math.min(.5f,getWidth()/(2*widthAtZoom())),hy=Math.min(.5f,getHeight()/(2*heightAtZoom()));
        cx=clamp(cx,hx,1-hx);cy=clamp(cy,hy,1-hy);
    }
    void reset(){if(zoom==1 && tile==null)return;zoom=1;cx=cy=.5f;tile=null;invalidate();}
    float doubleTapZoom(){
        if(zoom>1.015f)return 1;
        return preview==null?1:clamp(preview.originalWidth/(preview.image.getWidth()*fit()),2.5f,4);
    }
    void scaleAt(float scale,float fromX,float fromY,float toX,float toY){
        if(preview==null||widthAtZoom()==0)return;
        float u=(fromX-left())/widthAtZoom(),v=(fromY-top())/heightAtZoom();
        zoom=clamp(scale,1,MAX_ZOOM);
        cx=u-(toX-getWidth()*.5f)/widthAtZoom();cy=v-(toY-getHeight()*.5f)/heightAtZoom();
        if(zoom==1)tile=null;
        constrain();invalidate();
    }
    float pan(float dx,float dy){
        if(preview==null || zoom<=1 || widthAtZoom()==0)return dx;
        float old=left();cx-=dx/widthAtZoom();cy-=dy/heightAtZoom();
        constrain();invalidate();return dx-(left()-old);
    }
    RectF visiblePart(){
        float w=widthAtZoom(),h=heightAtZoom(),x=left(),y=top();
        return new RectF(Math.max(0,-x/w),Math.max(0,-y/h),Math.min(1,(getWidth()-x)/w),Math.min(1,(getHeight()-y)/h));
    }
    boolean needsDetail(){
        return preview!=null && preview.image.getWidth()<preview.originalWidth && widthAtZoom()>preview.image.getWidth()*1.08f;
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){constrain();}
    @Override protected void onDraw(Canvas c){
        if(preview==null){
            if(failed){
                paint.setColor(0xffc5c5c5);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(14*getResources().getDisplayMetrics().scaledDensity);
                c.drawText("无法读取这张照片",getWidth()*.5f,getHeight()*.5f,paint);paint.setColor(Color.WHITE);
            }
            return;
        }
        float x=left(),y=top(),w=widthAtZoom(),h=heightAtZoom();
        destination.set(x,y,x+w,y+h);c.drawBitmap(preview.image,null,destination,paint);
        if(tile!=null){
            c.save();c.translate(x,y);c.scale(w/tile.width,h/tile.height);
            c.concat(tile.upright);c.drawBitmap(tile.image,null,tile.raw,paint);c.restore();
        }
    }
}
