package dev.local.fieldcamera;

import android.graphics.*;
import android.os.*;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import java.io.IOException;

/** One outstanding readback at most. Neither camera delivery nor drawing waits for inference. */
final class AutoTracker {
    private final CameraEngine engine;
    private final CameraStage stage;
    private final Handler main=new Handler(Looper.getMainLooper()),worker;
    private final HandlerThread thread=new HandlerThread("Chroma subject AF",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final Runnable poll=this::poll,failed;
    private boolean economical;
    private volatile boolean closed;
    private int generation,angle,errors;
    private long suspendUntil;
    private Surface source;
    private int session;
    private float zoom;
    private final RectF crop=new RectF();

    // Worker only
    private Bitmap sample;
    private SubjectDetector model;
    private SubjectFollower follower;
    private int series=-1;

    AutoTracker(CameraStage stage,CameraEngine engine,Runnable failed){
        this.stage=stage;this.engine=engine;this.failed=failed;
        thread.start();worker=new Handler(thread.getLooper());
        main.postDelayed(poll,80);
    }
    void policy(int orientation,boolean eco){
        if(angle!=orientation){angle=orientation;reset();}
        economical=eco;
    }
    void reset(){generation++;}
    void defer(int ms){reset();suspendUntil=SystemClock.uptimeMillis()+ms;}
    private void schedule(int delay){
        if(!closed)main.postDelayed(poll,delay);
    }
    private boolean permitted(){
        return !closed && SystemClock.uptimeMillis()>=suspendUntil && engine.autoAllowed();
    }
    private Surface surface(){return (stage.live==null?stage.surface:stage.live).getHolder().getSurface();}
    private void poll(){
        if(closed)return;
        if(!permitted()){reset();schedule(180);return;}
        int w=stage.surface.getWidth(),h=stage.surface.getHeight();
        int fw=stage.frame.getWidth(),fh=stage.frame.getHeight();
        Surface current=surface();
        if(!current.isValid()||w<=0||h<=0||fw<=0||fh<=0){schedule(160);return;}
        RectF visible=new RectF(-stage.surface.getLeft()/(float)w,-stage.surface.getTop()/(float)h,
                (fw-stage.surface.getLeft())/(float)w,(fh-stage.surface.getTop())/(float)h);
        if(!visible.intersect(0,0,1,1)){schedule(160);return;}
        if(current!=source || session!=engine.sessionId()
                || zoom!=engine.zoom || !crop.equals(visible)){
            source=current;session=engine.sessionId();zoom=engine.zoom;
            crop.set(visible);reset();engine.stopAutomatic();
        }
        float scale=320f/Math.max(w,h);
        int width=Math.max(32,Math.round(w*scale)),height=Math.max(32,Math.round(h*scale));
        int token=generation,rotation=angle;boolean eco=economical;
        worker.post(()->read(current,width,height,visible,token,rotation,eco));
    }
    private void read(Surface current,int w,int h,RectF visible,int token,int rotation,boolean eco){
        if(closed)return;
        try{
            if(sample==null || sample.getWidth()!=w || sample.getHeight()!=h){
                if(sample!=null)sample.recycle();
                sample=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);follower=null;
            }
            PixelCopy.request(current,sample,status->{
                if(closed)return;
                if(status!=PixelCopy.SUCCESS){main.post(()->unavailable(token));return;}
                try{
                    if(model==null)model=new SubjectDetector(stage.getResources().getAssets());
                    if(follower==null||series!=token){follower=new SubjectFollower(model,w,h);series=token;}
                    SubjectFollower.Result result=follower.step(sample,visible,rotation,SystemClock.uptimeMillis(),eco);
                    main.post(()->deliver(token,result));
                }catch(IOException|RuntimeException|LinkageError|OutOfMemoryError ex){failure(ex);}
            },worker);
        }catch(IllegalArgumentException|IllegalStateException ex){main.post(()->unavailable(token));}
        catch(OutOfMemoryError ex){failure(ex);}
    }
    private void failure(Throwable ex){
        Log.w("ChromaAF","Automatic subject detection unavailable",ex);
        main.post(()->{if(!closed)failed.run();});
    }
    private void unavailable(int token){
        if(closed)return;
        if(token==generation && ++errors>=3){engine.stopAutomatic();reset();}
        if(errors>=8){failed.run();return;}
        schedule(200);
    }
    private void deliver(int token,SubjectFollower.Result result){
        if(closed)return;
        errors=0;
        if(token!=generation || !permitted() || source!=surface() || !source.isValid()
                || session!=engine.sessionId() || zoom!=engine.zoom){
            reset();schedule(120);return;
        }
        RectF b=result.box;
        if(b==null || !stage.inComposition(b.centerX(),b.centerY())){
            engine.stopAutomatic();
        }else{
            float u=b.centerX(),v=b.centerY();
            PointF sensor=stage.sensorPoint(u,v);
            if(engine.followAutomatic(sensor.x,sensor.y)){
                stage.aim(stage.surface.getLeft()+u*stage.surface.getWidth(),stage.surface.getTop()+v*stage.surface.getHeight());
                stage.showFocus(CameraEngine.Focus.IDLE);
                stage.tracking.automatic(b);
            }else defer(2500);
        }
        schedule(result.delay);
    }
    void close(){
        if(closed)return;
        closed=true;main.removeCallbacks(poll);engine.stopAutomatic();
        // Never recycle a buffer still owned by an in-flight PixelCopy.
        worker.post(()->{if(model!=null)model.close();thread.quitSafely();});
    }
}
