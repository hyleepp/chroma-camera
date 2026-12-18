package dev.local.fieldcamera;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.*;
import java.util.concurrent.*;

/** On-demand SDR proofs, using the same interpolation as saved JPEGs. */
final class SampleProofs {
    static final String[] SCENES={"火箭","人像","咖啡","猫咪"};
    static final int PORTRAIT=1;
    private static final String[] ASSETS={"rocket.jpg","portrait.png","coffee.jpg","chelsea.png"};
    interface Result {void ready(Bitmap original,Bitmap graded,String error);}
    private final AssetManager assets;
    private final LookLibrary library;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> running;
    private int generation;
    // Worker-thread caches. A library with many CUBEs still retains just one parsed table here.
    private String cubeId="";
    private Cube cube;
    private final Bitmap[] originals=new Bitmap[ASSETS.length];
    private final LruCache<String,Bitmap> proofs=new LruCache<String,Bitmap>(6*1024*1024){
        protected int sizeOf(String key,Bitmap b){return b.getAllocationByteCount();}
    };
    SampleProofs(AssetManager assets,LookLibrary library){this.assets=assets;this.library=library;}
    void cancel(){generation++;if(running!=null)running.cancel(true);}
    void close(){cancel();worker.shutdownNow();}
    void show(int scene,String id,Result result){
        cancel();int ticket=generation;
        running=worker.submit(()->{
            try{
                Bitmap original=originals[scene];
                if(original==null)originals[scene]=original=load(assets,scene);
                String version=id+"/"+library.revision(id);
                String key=version+"/"+scene;
                Bitmap graded=id.isEmpty()?original:proofs.get(key);
                if(graded==null){
                    if(!version.equals(cubeId)){cube=library.read(id);cubeId=version;}
                    graded=grade(original,cube);
                    proofs.put(key,graded);
                }
                Bitmap base=original,look=graded;
                main.post(()->{if(generation==ticket)result.ready(base,look,null);});
            }catch(Exception|OutOfMemoryError e){
                main.post(()->{if(generation==ticket)result.ready(null,null,CameraEngine.reason(e));});
            }
        });
    }
    static Bitmap load(AssetManager assets,int scene)throws IOException{
        try(InputStream in=assets.open("proofs/"+ASSETS[scene])){
            // Keep the original watermark and provenance in the APK. Decode the 1536×1024
            // portrait at 768×512 so grading a proof stays within the other samples' budget.
            BitmapFactory.Options options=new BitmapFactory.Options();
            if(scene==PORTRAIT)options.inSampleSize=2;
            Bitmap bitmap=BitmapFactory.decodeStream(in,null,options);
            if(bitmap==null)throw new IOException("样片无法读取");
            return bitmap;
        }
    }
    static Bitmap grade(Bitmap source,Cube cube)throws IOException{
        int w=source.getWidth(),h=source.getHeight(),rows=24;
        Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] pixels=new int[w*rows];
        for(int y=0;y<h;y+=rows){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            int n=Math.min(rows,h-y);
            source.getPixels(pixels,0,w,0,y,w,n);cube.apply(pixels,n*w);
            out.setPixels(pixels,0,w,0,y,w,n);
        }
        if(cube.preset!=null && (cube.preset.finish[0]!=0 || cube.preset.finish[3]!=0))
            RawDeveloper.finishProof(out,cube.preset.finish);
        return out;
    }
}
