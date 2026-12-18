package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.util.Arrays;

/** Samples the displayed camera surface, before UI overlays and after an optional live LUT. */
final class PreviewHistogram extends View {
    private static final int SIDE=80, BINS=48;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape=new Path();
    private final Runnable sample=this::sample;
    private HandlerThread thread;
    private Handler worker;
    private Bitmap thumbnail;
    private final int[] pixels=new int[SIDE*SIDE], counts=new int[BINS], displayed=new int[BINS];
    private SurfaceView source;
    private int generation, interval, peak;
    private boolean inFlight, unavailable, closed;

    PreviewHistogram(Context context){
        super(context);paint.setTypeface(getResources().getFont(R.font.interface_text));setVisibility(GONE);setContentDescription("取景亮度直方图");
    }
    void source(SurfaceView next,boolean lowPower){
        interval=lowPower?1000:350;
        if(source==next||closed)return;
        generation++;source=next;peak=0;unavailable=false;
        main.removeCallbacks(sample);setVisibility(next==null?GONE:VISIBLE);invalidate();
        if(next!=null)main.post(sample);
    }
    private void sample(){
        if(source==null||inFlight||closed)return;
        Surface surface=source.getHolder().getSurface();
        View frame=(View)source.getParent();
        if(!surface.isValid()||frame.getWidth()==0||source.getWidth()==0||source.getHeight()==0){
            main.postDelayed(sample,interval);return;
        }
        // Both preview surfaces are centered and clipped by the selected composition frame.
        int width=Math.max(1,Math.min(SIDE,Math.round(SIDE*frame.getWidth()/(float)source.getWidth())));
        int height=Math.max(1,Math.min(SIDE,Math.round(SIDE*frame.getHeight()/(float)source.getHeight())));
        int token=generation;
        if(thread==null){
            thread=new HandlerThread("Preview histogram",android.os.Process.THREAD_PRIORITY_BACKGROUND);thread.start();
            worker=new Handler(thread.getLooper());thumbnail=Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888);
        }
        inFlight=true;
        worker.post(()->{
            try{PixelCopy.request(surface,thumbnail,result->{
                if(result==PixelCopy.SUCCESS){
                    thumbnail.getPixels(pixels,0,SIDE,0,0,SIDE,SIDE);
                    Arrays.fill(counts,0);
                    int x=(SIDE-width)/2,y=(SIDE-height)/2;
                    for(int row=y;row<y+height;row++)for(int i=row*SIDE+x,end=i+width;i<end;i++){
                        int p=pixels[i];
                        int luma=(54*((p>>16)&255)+183*((p>>8)&255)+19*(p&255))>>8;
                        counts[luma*BINS/256]++;
                    }
                }
                main.post(()->finished(token,result==PixelCopy.SUCCESS));
            },worker);}catch(IllegalArgumentException|IllegalStateException e){main.post(()->finished(token,false));}
        });
    }
    private void finished(int token,boolean ok){
        inFlight=false;
        if(closed){releaseWorker();return;}
        if(source==null)return;
        if(token==generation){
            unavailable=!ok;peak=0;
            if(ok){
                System.arraycopy(counts,0,displayed,0,BINS);
                for(int n:displayed)peak=Math.max(peak,n);
            }
            invalidate();
        }
        main.postDelayed(sample,token!=generation?0:ok?interval:1200);
    }
    void close(){
        source(null,false);closed=true;
        if(!inFlight)releaseWorker();
    }
    private void releaseWorker(){
        if(thread!=null){thread.quitSafely();thread=null;worker=null;thumbnail.recycle();thumbnail=null;}
    }
    @Override protected void onDraw(Canvas canvas){
        float density=getResources().getDisplayMetrics().density,pad=4*density;
        float w=getWidth(),h=getHeight(),base=h-pad;
        paint.setColor(0x9e111111);canvas.drawRoundRect(0,0,w,h,5*density,5*density,paint);
        if(unavailable){
            paint.setColor(0xffdfdfdc);paint.setTextSize(9*density);
            canvas.drawText("暂不可用",pad,h*.65f,paint);return;
        }
        paint.setColor(0x70999992);canvas.drawRect(pad,base,w-pad,base+density,paint);
        if(peak==0)return;
        float step=(w-2*pad)/BINS;
        shape.reset();shape.moveTo(pad,base);
        for(int i=0;i<BINS;i++){
            float y=base-(h-2*pad)*displayed[i]/peak;
            shape.lineTo(pad+i*step,y);shape.lineTo(pad+(i+1)*step,y);
        }
        shape.lineTo(w-pad,base);shape.close();paint.setColor(0xe6f2f1ef);canvas.drawPath(shape,paint);
    }
}
