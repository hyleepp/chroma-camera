package dev.local.fieldcamera;

import android.view.Surface;
import android.view.SurfaceHolder;

/** Vote only on a visible display surface. A recreated Surface needs its own vote. */
final class PreviewRateHint implements SurfaceHolder.Callback {
    private final SurfaceHolder holder;
    private int rate,applied=-1;
    PreviewRateHint(SurfaceHolder holder){this.holder=holder;holder.addCallback(this);}
    void set(int fps){rate=fps;apply();}
    private void apply(){
        Surface surface=holder.getSurface();
        if(applied==rate || surface==null || !surface.isValid())return;
        try{surface.setFrameRate(rate,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);applied=rate;}
        catch(IllegalArgumentException|IllegalStateException ignored){/* Refresh selection is optional. */}
    }
    public void surfaceCreated(SurfaceHolder h){applied=-1;apply();}
    public void surfaceChanged(SurfaceHolder h,int format,int w,int height){apply();}
    public void surfaceDestroyed(SurfaceHolder h){applied=-1;}
}
