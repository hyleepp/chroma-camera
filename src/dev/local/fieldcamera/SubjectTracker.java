package dev.local.fieldcamera;

import android.graphics.Bitmap;
import android.graphics.RectF;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import java.util.Arrays;

/** A small readback only while the photographer has selected a subject. */
final class SubjectTracker {
    interface Listener {void found(RectF box);void lost();}
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HandlerThread thread=new HandlerThread("Subject tracking",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler worker;
    private final Listener listener;
    private final Surface visibleSurface;
    private Surface source;
    private final Bitmap sample;
    private final int[] pixels;
    private final Patch patch;
    private final float x,y;
    private boolean seeded;
    private int misses;
    private volatile boolean stopped;
    SubjectTracker(SurfaceView view,float x,float y,Listener listener){
        visibleSurface=view.getHolder().getSurface();
        Surface raw=view instanceof LivePreview?((LivePreview)view).trackingInput():null;
        source=raw!=null && raw.isValid()?raw:visibleSurface;this.x=x;this.y=y;this.listener=listener;
        float scale=208f/Math.max(1,Math.max(view.getWidth(),view.getHeight()));
        int w=Math.max(24,Math.round(view.getWidth()*scale)),h=Math.max(24,Math.round(view.getHeight()*scale));
        sample=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);pixels=new int[w*h];patch=new Patch(w,h);
        thread.start();worker=new Handler(thread.getLooper());worker.post(this::sample);
    }
    private void sample(){
        if(stopped)return;
        try{PixelCopy.request(source,sample,status->{
            if(stopped)return;
            boolean valid=false;
            if(status==PixelCopy.SUCCESS){
                sample.getPixels(pixels,0,patch.width,0,0,patch.width,patch.height);
                valid=seeded?patch.move(pixels):patch.seed(pixels,x,y);
                if(!seeded && !valid){lost();return;}
                seeded=true;
            }
            if(valid){
                RectF box=patch.bounds();misses=0;main.post(()->{if(!stopped)listener.found(box);});
            }else if(!seeded && source!=visibleSurface && misses>=1){
                source=visibleSurface;misses=0;
            }else if(++misses>=3){lost();return;}
            worker.postDelayed(this::sample,100);
        },worker);}catch(IllegalArgumentException|IllegalStateException e){
            if(!seeded && source!=visibleSurface){source=visibleSurface;worker.post(this::sample);}
            else lost();
        }
    }
    private void lost(){main.post(()->{if(!stopped)listener.lost();});}
    void close(){stopped=true;worker.removeCallbacksAndMessages(null);thread.quitSafely();}
    /** Brightness-normalized correlation. Reject flat patches and ambiguous duplicate matches. */
    static final class Patch {
        final int width,height;
        private static final int R=7, STEP=2, SIDE=2*R+1, N=SIDE*SIDE, EDGE=R*STEP;
        private final int[] reference=new int[N],luma;
        private static final int SEARCH=16, WINDOW=2*SEARCH+1;
        private final double[] scores=new double[WINDOW*WINDOW];
        private final int[] offsets=new int[N];
        private int cx,cy,extent=EDGE,bestX,bestY,bestExtent;
        private double energy,mean,best;
        Patch(int width,int height){this.width=width;this.height=height;luma=new int[width*height];}
        private void convert(int[] argb){
            for(int i=0;i<luma.length;i++){
                int p=argb[i];luma[i]=(54*((p>>>16)&255)+183*((p>>>8)&255)+19*(p&255))>>8;
            }
        }
        boolean seed(int[] pixels,float x,float y){
            if(width<=2*EDGE || height<=2*EDGE)return false;
            convert(pixels);cx=Math.max(EDGE,Math.min(width-EDGE-1,Math.round(x*width)));cy=Math.max(EDGE,Math.min(height-EDGE-1,Math.round(y*height)));
            double sum=0,sq=0;int n=0;
            for(int j=-EDGE;j<=EDGE;j+=STEP)for(int i=-EDGE;i<=EDGE;i+=STEP){
                int v=luma[(cy+j)*width+cx+i];reference[n++]=v;sum+=v;sq+=v*v;
            }
            mean=sum/N;energy=sq-sum*mean;return energy>36*N;
        }
        private void search(int radius){
            int n=0;
            for(int j=-R;j<=R;j++)for(int i=-R;i<=R;i++)
                offsets[n++]=Math.round(j*radius/(float)R)*width+Math.round(i*radius/(float)R);
            int left=Math.max(radius,cx-SEARCH),right=Math.min(width-radius-1,cx+SEARCH);
            int top=Math.max(radius,cy-SEARCH),bottom=Math.min(height-radius-1,cy+SEARCH);
            for(int y=top;y<=bottom;y++)for(int x=left;x<=right;x++){
                int sum=0,sq=0,dot=0,at=y*width+x;
                for(int i=0;i<N;i++){
                    int v=luma[at+offsets[i]];sum+=v;sq+=v*v;dot+=v*reference[i];
                }
                double var=sq-(double)sum*sum/N;
                double score=var>16*N?(dot-mean*sum)/Math.sqrt(var*energy):-1;
                int cell=(y-cy+SEARCH)*WINDOW+x-cx+SEARCH;
                if(score>scores[cell])scores[cell]=score;
                if(score>best){best=score;bestX=x;bestY=y;bestExtent=radius;}
            }
        }
        boolean move(int[] pixels){
            convert(pixels);Arrays.fill(scores,-1);best=-1;
            search(extent);
            if(best<.92){
                int step=Math.max(1,Math.round(extent*.12f));
                if(extent-step>=8)search(extent-step);
                if(extent+step<=30)search(extent+step);
            }
            if(best<.72)return false;
            for(int i=0;i<scores.length;i++){
                int dx=cx-SEARCH+i%WINDOW-bestX,dy=cy-SEARCH+i/WINDOW-bestY;
                if((Math.abs(dx)>5 || Math.abs(dy)>5) && best-scores[i]<.045)return false;
            }
            cx=bestX;cy=bestY;extent=bestExtent;return true;
        }
        RectF bounds(){
            return new RectF((cx-extent)/(float)width,(cy-extent)/(float)height,(cx+extent+1)/(float)width,(cy+extent+1)/(float)height);
        }
    }
}
