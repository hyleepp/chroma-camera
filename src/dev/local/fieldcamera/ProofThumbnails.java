package dev.local.fieldcamera;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.IOException;
import java.util.concurrent.*;

/** One low priority queue for visible tiles only. Independent of the selected full-size proof. */
final class ProofThumbnails {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),r->new Thread(()->{
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            },"Proof thumbnails"));
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(4*1024*1024){
        @Override protected int sizeOf(String key,Bitmap b){return b.getAllocationByteCount();}
    };
    private final Bitmap[] small=new Bitmap[SampleProofs.SCENES.length];
    private final AssetManager assets;
    private final LookLibrary library;
    private int generation;
    ProofThumbnails(Context context,LookLibrary library){
        this.assets=context.getAssets();this.library=library;
    }
    private Bitmap source(int scene)throws IOException{
        if(small[scene]==null){
            Bitmap full=SampleProofs.load(assets,scene);
            float scale=Math.min(1f,240f/Math.max(full.getWidth(),full.getHeight()));
            small[scene]=Bitmap.createScaledBitmap(full,Math.round(full.getWidth()*scale),Math.round(full.getHeight()*scale),true);
        }
        return small[scene];
    }
    void pause(){
        generation++;
        worker.getQueue().clear();
    }
    void close(){pause();worker.shutdownNow();}
    final class Tile extends ImageView {
        private String key;
        private FutureTask<Void> task;
        private int pass;
        Tile(Context c){
            super(c);setScaleType(ScaleType.CENTER_CROP);
            setBackground(CameraStyle.finish(c,6,0,CameraStyle.FRAME,CameraStyle.GRAPHITE));
            setClipToOutline(true);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void release(){
            if(task!=null){task.cancel(false);worker.remove(task);task=null;}
            key=null;
        }
        void bind(int scene,String id){
            String token=scene+"/"+id+"/"+library.revision(id);
            if(pass==generation && token.equals(key))return;
            release();key=token;pass=generation;
            Bitmap cached=cache.get(key);
            // Preserve the disclosure in the lower right even on narrow tiles.
            setScaleType(scene==SampleProofs.PORTRAIT?ScaleType.FIT_CENTER:ScaleType.CENTER_CROP);
            setImageBitmap(cached);
            if(cached!=null || worker.isShutdown())return;
            final int ticket=generation;
            task=new FutureTask<>(()->{
                try{
                    Bitmap tile=cache.get(token);
                    if(tile==null){
                        Bitmap base=source(scene);
                        tile=id.isEmpty()?base:SampleProofs.grade(base,library.read(id));
                        cache.put(token,tile);
                    }
                    Bitmap result=tile;
                    main.post(()->{if(ticket==generation && token.equals(key))setImageBitmap(result);});
                }catch(IOException|RuntimeException|OutOfMemoryError failure){
                    // Leave a broken file selectable for diagnosis and removal.
                    main.post(()->{
                        if(ticket==generation && token.equals(key)){
                            setScaleType(ScaleType.CENTER);
                            setImageDrawable(new CameraGlyph(getContext(),CameraGlyph.Symbol.INFO,20,CameraStyle.MUTE));
                        }
                    });
                }
            },null);
            worker.execute(task);
        }
    }
}
