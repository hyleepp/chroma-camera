package dev.local.fieldcamera;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.io.*;

/** Only the current JPEG has an open region decoder. All decoder access is serialized on this thread. */
final class GalleryTiles {
    static final class Tile {
        final Bitmap image;
        final Rect raw;
        final Matrix upright;
        final int width,height,sample;
        final RectF covered;
        Tile(Bitmap b,Rect r,Matrix m,int w,int h,int s,RectF covered){
            image=b;raw=r;upright=m;width=w;height=h;sample=s;this.covered=covered;
        }
        boolean covers(RectF visible,float screenWidth){
            return covered.contains(visible) && (sample==1 || sample<=width/screenWidth);
        }
    }
    private final ContentResolver resolver;
    private final Handler main=new Handler(Looper.getMainLooper()),worker;
    private final HandlerThread thread=new HandlerThread("Album detail",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private volatile int generation;
    private long openId=-1;
    private BitmapRegionDecoder decoder;
    private Matrix upright;
    private int width,height;
    GalleryTiles(ContentResolver resolver){this.resolver=resolver;thread.start();worker=new Handler(thread.getLooper());}
    void clear(){generation++;worker.removeCallbacksAndMessages(null);worker.post(this::closeDecoder);}
    void stop(){clear();thread.quitSafely();}
    private void closeDecoder(){if(decoder!=null)decoder.recycle();decoder=null;openId=-1;}
    private void open(long id)throws IOException{
        if(openId==id && decoder!=null)return;
        closeDecoder();
        Uri uri=ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,id);
        int orientation=1;
        try(InputStream in=resolver.openInputStream(uri)){
            if(in!=null)orientation=new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }
        try(InputStream in=resolver.openInputStream(uri)){
            if(in==null)throw new FileNotFoundException();
            decoder=BitmapRegionDecoder.newInstance(in,false);
        }
        int w=decoder.getWidth(),h=decoder.getHeight();
        float[] matrix;
        switch(orientation){
            case 2:matrix=new float[]{-1,0,w,0,1,0,0,0,1};break;
            case 3:matrix=new float[]{-1,0,w,0,-1,h,0,0,1};break;
            case 4:matrix=new float[]{1,0,0,0,-1,h,0,0,1};break;
            case 5:matrix=new float[]{0,1,0,1,0,0,0,0,1};break;
            case 6:matrix=new float[]{0,-1,h,1,0,0,0,0,1};break;
            case 7:matrix=new float[]{0,-1,h,-1,0,w,0,0,1};break;
            case 8:matrix=new float[]{0,1,0,-1,0,w,0,0,1};break;
            default:matrix=new float[]{1,0,0,0,1,0,0,0,1};
        }
        boolean transpose=orientation>=5 && orientation<=8;
        width=transpose?h:w;height=transpose?w:h;upright=new Matrix();upright.setValues(matrix);openId=id;
    }
    void request(GalleryPhoto page){
        RectF visible=page.visiblePart();float screenWidth=page.widthAtZoom();
        if(page.tile!=null && page.tile.covers(visible,screenWidth))return;
        int token=++generation;
        worker.removeCallbacksAndMessages(null);
        worker.post(()->{
            try{
                open(page.id);if(generation!=token)return;
                RectF padded=new RectF(visible);
                padded.inset(-visible.width()*.125f,-visible.height()*.125f);
                padded.intersect(0,0,1,1);
                RectF source=new RectF(padded.left*width,padded.top*height,padded.right*width,padded.bottom*height);
                Matrix inverse=new Matrix();upright.invert(inverse);inverse.mapRect(source);
                Rect raw=new Rect();source.roundOut(raw);
                if(!raw.intersect(0,0,decoder.getWidth(),decoder.getHeight()))return;
                int s=1;
                while(s*2<=width/screenWidth || (long)raw.width()*raw.height()/((long)s*s)>6_000_000L)s*=2;
                BitmapFactory.Options opt=new BitmapFactory.Options();opt.inSampleSize=s;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
                Bitmap b=decoder.decodeRegion(raw,opt);
                if(b==null)return;
                if(generation!=token){b.recycle();return;}
                b.prepareToDraw();
                Tile tile=new Tile(b,raw,upright,width,height,s,padded);
                main.post(()->{
                    if(generation==token && page.isAttachedToWindow() && page.needsDetail()){page.tile=tile;page.invalidate();}
                    else b.recycle();
                });
            }catch(IOException|RuntimeException|OutOfMemoryError ignored){/* The fitted preview remains available. */}
        });
    }
}
