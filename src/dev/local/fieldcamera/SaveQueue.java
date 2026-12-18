package dev.local.fieldcamera;

import android.content.*;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureResult;
import android.os.*;
import android.util.Log;
import java.util.concurrent.*;

/** One ordered queue for the entire process. Reservations include exposures not yet delivered by Camera2. */
final class SaveQueue {
    interface Observer {
        void changed();
        void saved(PhotoStore.Output out,boolean raw);
        void exportError();
    }
    static final int SLOTS=3;
    private static SaveQueue instance;
    static SaveQueue get(Context context){
        if(instance==null)instance=new SaveQueue(context.getApplicationContext());
        return instance;
    }
    static final class Slot {
        long rawBytes;
        final boolean proof;
        boolean done;
        Slot(long bytes,boolean proof){rawBytes=bytes;this.proof=proof;}
    }
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService workers=Executors.newSingleThreadExecutor(r->new Thread(()->{
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    },"Photo export"));
    private final long rawBudget=Math.min(192L<<20,Runtime.getRuntime().maxMemory()/2);
    Observer observer;
    SaveService service;
    int pending, photos;
    private long rawBytes;
    private SaveQueue(Context context){this.context=context;}
    int rawCapacity(long bytes){return (int)Math.max(1,Math.min(SLOTS,rawBudget/Math.max(1,bytes)));}
    boolean hasRoom(long bytes){return pending<SLOTS && (bytes==0 || rawBytes==0 || bytes<=rawBudget-rawBytes);}
    Slot reserve(long bytes,boolean proof){
        if(!hasRoom(bytes))return null;
        pending++;rawBytes+=bytes;if(!proof)photos++;
        return new Slot(bytes,proof);
    }
    // Call immediately after Camera2 accepts the request, while still in the foreground.
    void protect(Slot slot){
        if(!slot.proof && photos==1){
            try{context.startForegroundService(new Intent(context,SaveService.class));}
            catch(RuntimeException e){Log.w("ChromaSave","Background protection unavailable",e);}
        }
    }
    private void releaseRaw(Slot slot){
        rawBytes-=slot.rawBytes;slot.rawBytes=0;
    }
    void release(Slot slot){
        if(slot==null || slot.done)return;
        slot.done=true;pending--;releaseRaw(slot);
        if(!slot.proof && --photos==0 && service!=null)service.stopWhenEmpty();
    }
    void submit(Slot slot,PhotoStore.Shot shot,CaptureStream.Frame jpeg,CaptureStream.Frame raw,
                CaptureResult result,CameraCharacteristics characteristics,String lensRecord,Observer origin){
        final long queued=SystemClock.elapsedRealtime();
        workers.execute(()->{
            PhotoStore.Output saved=null;String fault=null;
            try{saved=PhotoStore.process(context,shot,jpeg,raw,result,characteristics,()->main.post(()->{
                releaseRaw(slot);
                if(observer!=null)observer.changed();
            }),()->{
                if(jpeg.capacityLimited())main.post(()->{if(observer!=null)observer.changed();});
            });}
            catch(Exception|OutOfMemoryError e){Log.w("ChromaSave","Export failed",e);fault="保存失败："+CameraEngine.reason(e);}
            finally{jpeg.close();if(raw!=null)raw.close();}
            final String why=fault;final PhotoStore.Output output=saved;
            long exportMs=SystemClock.elapsedRealtime()-queued;
            main.post(()->{
                if(output!=null && output.jpeg!=null)
                    context.getSharedPreferences("camera",Context.MODE_PRIVATE).edit().putString("last",output.jpeg.toString()).putString("last_optics",output.name+".jpg\n"+lensRecord+"\n相机返回 JPEG "+PhotoSizes.dimensions(output.sourceWidth,output.sourceHeight)
                            +(output.framed?"\n画面净尺寸 "+PhotoSizes.dimensions(output.photoWidth,output.photoHeight):"")
                            +"\n已存 JPEG "+PhotoSizes.dimensions(output.width,output.height)
                            +(output.framed?" · 白框水印":"")+(output.development.isEmpty()?"":"\n"+output.development)+"\n后台处理与写入（含排队） "+exportMs+" ms"+(output.rawWidth>0?"\n已存 DNG "+PhotoSizes.dimensions(output.rawWidth,output.rawHeight):"")).apply();
                if(why!=null)context.getSharedPreferences("camera",Context.MODE_PRIVATE).edit().putString("export_error",why).apply();
                release(slot);
                if(output!=null && output.proof!=null && observer!=origin){output.proof.recycle();}
                else if(observer!=null){
                    if(why!=null)observer.exportError();
                    else observer.saved(output,shot.raw);
                }
                if(observer!=null)observer.changed();
            });
        });
    }
}
