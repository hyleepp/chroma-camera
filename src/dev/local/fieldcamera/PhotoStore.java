package dev.local.fieldcamera;

import android.content.*;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.*;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Size;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class PhotoStore {
    static final String ALBUM_PATH=Environment.DIRECTORY_DCIM+"/Chroma/";
    // Keep the old gallery and thumbnail available without moving any originals.
    private static final String LEGACY_PATH=Environment.DIRECTORY_DCIM+"/Suying/";
    static android.database.Cursor pictures(ContentResolver resolver){
        return resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,new String[]{"_id","datetaken","date_added"},
                "relative_path IN (?,?) AND mime_type=? AND is_pending=0",
                new String[]{ALBUM_PATH,LEGACY_PATH,"image/jpeg"},"date_added DESC, _id DESC");
    }
    static final class Shot {
        final long capturedAt=System.currentTimeMillis();
        final long pressedNanos;
        final float aspect;
        final int degrees;
        final Cube cube;
        final String proofLabel;
        final boolean proof,raw,framed;
        Shot(float a,int d,Cube c,String proofLabel,boolean raw,long eventUptime,boolean framed){
            pressedNanos=SystemClock.elapsedRealtimeNanos()-Math.max(0,SystemClock.uptimeMillis()-eventUptime)*1_000_000L;
            aspect=a;degrees=d;cube=c;this.proofLabel=proofLabel;proof=proofLabel!=null;this.raw=raw;
            this.framed=framed&&!proof;
        }
    }
    static final class Output {Uri jpeg; Bitmap proof; String name,development=""; boolean framed; int photoWidth,photoHeight,width,height,sourceWidth,sourceHeight,rawWidth,rawHeight;}
    static Rect crop(int w,int h,float ratio) {
        if(ratio<=0)return new Rect(0,0,w,h);
        float target=w>=h?ratio:1/ratio;int cw=w,ch=h;
        if(w/(float)h>target)cw=Math.max(1,Math.round(h*target));else ch=Math.max(1,Math.round(w/target));
        int x=(w-cw)/2,y=(h-ch)/2;return new Rect(x,y,x+cw,y+ch);
    }
    /** Independent cursors over the ImageReader's compressed JPEG; the frame stays acquired while read. */
    private static final class JpegInput extends InputStream {
        private final ByteBuffer buffer;
        private int mark;
        JpegInput(ByteBuffer data){buffer=data.duplicate();mark=buffer.position();}
        @Override public int read(){return buffer.hasRemaining()?buffer.get()&255:-1;}
        @Override public int read(byte[] dest,int offset,int count){
            if(count==0)return 0;int n=Math.min(buffer.remaining(),count);if(n==0)return -1;
            buffer.get(dest,offset,n);return n;
        }
        @Override public long skip(long count){
            int n=(int)Math.max(0,Math.min(count,buffer.remaining()));buffer.position(buffer.position()+n);return n;
        }
        @Override public int available(){return buffer.remaining();}
        @Override public boolean markSupported(){return true;}
        @Override public void mark(int limit){mark=buffer.position();}
        @Override public void reset(){buffer.position(mark);}
    }
    private static void grade(Bitmap bitmap,Cube table) {
        if(table==null)return;
        int w=bitmap.getWidth(),h=bitmap.getHeight(),stride=48;
        int[] tile=new int[w*Math.min(h,stride)];
        for(int y=0;y<h;y+=stride){
            int n=Math.min(stride,h-y);
            bitmap.getPixels(tile,0,w,0,y,w,n);table.apply(tile,n*w);
            bitmap.setPixels(tile,0,w,0,y,w,n);
        }
    }
    private static Bitmap upright(Bitmap src,int orientation) {
        Matrix m=new Matrix();
        switch(orientation){
            case 2:m.setScale(-1,1);break;
            case 3:m.setRotate(180);break;
            case 4:m.setScale(1,-1);break;
            case 5:m.setRotate(90);m.postScale(-1,1);break;
            case 6:m.setRotate(90);break;
            case 7:m.setRotate(270);m.postScale(-1,1);break;
            case 8:m.setRotate(270);break;
            default:return src;
        }
        Bitmap b=Bitmap.createBitmap(src,0,0,src.getWidth(),src.getHeight(),m,true);if(b!=src)src.recycle();return b;
    }
    private static final String[] TAGS={"Make","Model","Orientation","DateTime","DateTimeOriginal","DateTimeDigitized",
            "SubSecTimeOriginal","OffsetTimeOriginal","ExposureTime","FNumber","PhotographicSensitivity","ISOSpeedRatings",
            "FocalLength","FocalLengthIn35mmFilm","ExposureBiasValue","ExposureProgram","MeteringMode","Flash","WhiteBalance",
            "LensMake","LensModel","DigitalZoomRatio","ExposureMode","LightSource"};
    private static Uri pending(ContentResolver resolver,String name,String mime) throws IOException {
        ContentValues v=new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH,ALBUM_PATH);
        v.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri u=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(u==null)throw new IOException("系统未分配相册文件");return u;
    }
    private static OutputStream stream(ContentResolver r,Uri u) throws IOException {
        OutputStream out=r.openOutputStream(u,"w");if(out==null)throw new IOException("无法写入相册");return out;
    }
    private static void publish(ContentResolver r,List<Uri> files) throws Exception {
        ArrayList<ContentProviderOperation> ops=new ArrayList<>();
        for(Uri u:files)ops.add(ContentProviderOperation.newUpdate(u).withValue(MediaStore.MediaColumns.IS_PENDING,0).withExpectedCount(1).build());
        r.applyBatch(MediaStore.AUTHORITY,ops);
    }
    private static int exifOrientation(int degrees){return degrees==90?6:degrees==180?3:degrees==270?8:1;}
    static Output process(Context ctx,Shot shot,CaptureStream.Frame jpegFrame,CaptureStream.Frame rawFrame,CaptureResult result,
                          CameraCharacteristics chars,Runnable rawConsumed,Runnable jpegConsumed) throws Exception {
        ContentResolver resolver=ctx.getContentResolver(); ArrayList<Uri> files=new ArrayList<>();
        Output o=new Output();File tmp=null,backup=null;Bitmap bitmap=null;boolean success=false,developed=false,rawWritten=false;
        boolean recipe=shot.cube!=null && shot.cube.preset!=null && !shot.proof;
        Uri rawUri=null;
        try {
            ByteBuffer jpeg=jpegFrame.jpegBuffer();
            o.name="Chroma_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.ROOT).format(new Date(shot.capturedAt));
            if(rawFrame!=null){
                o.rawWidth=rawFrame.image.getWidth();o.rawHeight=rawFrame.image.getHeight();
                Uri raw=pending(resolver,o.name+".dng","image/x-adobe-dng");files.add(raw);rawUri=raw;
                try(DngCreator creator=new DngCreator(chars,result); OutputStream out=stream(resolver,raw)){
                    creator.setOrientation(exifOrientation(shot.degrees));creator.writeImage(out,rawFrame.image);
                } finally {rawFrame.close();rawConsumed.run();}
                rawWritten=true;
            }
            BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeStream(new JpegInput(jpeg),null,bounds);
            if(bounds.outWidth<=0||bounds.outHeight<=0)throw new IOException("相机返回了无效的 JPEG");
            Rect rect=crop(bounds.outWidth,bounds.outHeight,shot.aspect);
            o.sourceWidth=bounds.outWidth;o.sourceHeight=bounds.outHeight;
            o.width=rect.width();o.height=rect.height();
            boolean edit=shot.framed||shot.proof||shot.cube!=null||rect.width()!=bounds.outWidth||rect.height()!=bounds.outHeight;
            if(edit) {
                ExifInterface exif=new ExifInterface(new JpegInput(jpeg));
                if(recipe && rawUri!=null){
                    // Retain a fallback JPEG on disk. The camera can reuse its buffer during RAW development.
                    backup=File.createTempFile("camera-",".jpg",ctx.getCacheDir());
                    try(FileOutputStream out=new FileOutputStream(backup)){
                        FileChannel channel=out.getChannel();ByteBuffer copy=jpeg.duplicate();
                        while(copy.hasRemaining())channel.write(copy);
                    }
                    jpegFrame.close();jpegConsumed.run();
                    int longEdge=Math.max(rect.width(),rect.height()), shortEdge=Math.min(rect.width(),rect.height());
                    int w=o.rawWidth>=o.rawHeight?longEdge:shortEdge,h=o.rawWidth>=o.rawHeight?shortEdge:longEdge;
                    try{
                        RawDeveloper.Result processed=RawDeveloper.develop(ctx,rawUri,shot.cube.preset,result,chars,w,h,
                                bounds.outWidth,bounds.outHeight,backup,rect);
                        bitmap=processed.bitmap;
                        developed=true;o.width=bitmap.getWidth();o.height=bitmap.getHeight();
                        o.development="已从 DNG 显影 · LibRaw + XMP · "+processed.source;
                    }catch(IOException|RuntimeException|OutOfMemoryError e){
                        android.util.Log.w("ChromaRAW","RAW development failed",e);
                        o.development="已保留 DNG，JPEG 使用预览 LUT · "+CameraEngine.reason(e);
                    }
                }else if(recipe)o.development="已保存 JPEG · 已应用 XMP 色表";
                if(!developed){
                    BitmapFactory.Options opt=new BitmapFactory.Options();opt.inMutable=true;
                    opt.inPreferredConfig=Bitmap.Config.ARGB_8888;opt.inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB);
                    opt.inSampleSize=1;
                    if(shot.proof)while(Math.max(rect.width(),rect.height())/opt.inSampleSize>960)opt.inSampleSize*=2;
                    try(InputStream source=backup==null?new JpegInput(jpeg):new FileInputStream(backup)){
                        BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(source,false);Bitmap reuse=null;
                        try{
                            if(shot.cube!=null){
                                int scale=opt.inSampleSize;
                                reuse=Bitmap.createBitmap((rect.width()+scale-1)/scale,(rect.height()+scale-1)/scale,Bitmap.Config.ARGB_8888);
                                opt.inBitmap=reuse;
                            }
                            bitmap=decoder.decodeRegion(rect,opt);
                        }finally{decoder.recycle();if(reuse!=null && bitmap!=reuse)reuse.recycle();}
                    }
                    if(bitmap==null)throw new IOException("JPEG 解码失败");
                    if(backup==null){jpegFrame.close();jpegConsumed.run();}
                    if(shot.cube!=null && !bitmap.isMutable()){
                        Bitmap writable=bitmap.copy(Bitmap.Config.ARGB_8888,true);
                        if(writable==null)throw new IOException("无法分配调色像素");
                        bitmap.recycle();bitmap=writable;
                    }
                    grade(bitmap,shot.cube);
                }
                if(shot.proof){
                    o.name=shot.proofLabel;
                    o.proof=upright(bitmap,exif.getAttributeInt("Orientation",1));bitmap=null;success=true;return o;
                }
                // The frame is outside the image. Never grade the white margin or
                // the logo. Capture-time preference also survives queued exports.
                if(shot.framed){
                    int orientation=developed?exifOrientation(shot.degrees):exif.getAttributeInt("Orientation",1);
                    try{
                        Bitmap print=PrintFrame.compose(ctx,bitmap,orientation);
                        bitmap.recycle();bitmap=print;
                        o.photoWidth=orientation>=5&&orientation<=8?o.height:o.width;
                        o.photoHeight=orientation>=5&&orientation<=8?o.width:o.height;
                        o.width=print.getWidth();o.height=print.getHeight();o.framed=true;
                    }catch(OutOfMemoryError|RuntimeException e){
                        android.util.Log.w("ChromaPrint","Keeping image without paper frame",e);
                        o.development="白框添加失败，已保留无框照片"+(o.development.isEmpty()?"":"\n"+o.development);
                    }
                }
                tmp=File.createTempFile("processed-",".jpg",ctx.getCacheDir());
                try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){
                    if(!bitmap.compress(Bitmap.CompressFormat.JPEG,95,out))throw new IOException("JPEG 编码失败");
                }
                bitmap.recycle();bitmap=null;
                ExifInterface dest=new ExifInterface(tmp.getAbsolutePath());
                for(String tag:TAGS){String v=exif.getAttribute(tag);if(v!=null)dest.setAttribute(tag,v);}
                if(o.framed)dest.setAttribute("Orientation","1");
                else if(developed)dest.setAttribute("Orientation",""+exifOrientation(shot.degrees));
                dest.setAttribute("PixelXDimension",""+o.width);dest.setAttribute("PixelYDimension",""+o.height);
                String software=ctx.getString(R.string.app_name)+" "+ctx.getString(R.string.app_version);
                dest.setAttribute("Software",developed?software+" / LibRaw 0.22.2":software);dest.saveAttributes();
            }
            o.jpeg=pending(resolver,o.name+".jpg","image/jpeg");files.add(o.jpeg);
            try(OutputStream out=stream(resolver,o.jpeg)){
                if(tmp==null){
                    WritableByteChannel dest=Channels.newChannel(out);
                    while(jpeg.hasRemaining())dest.write(jpeg);
                }
                else try(InputStream in=new FileInputStream(tmp)){
                    byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
                }
            }
            if(!edit){jpegFrame.close();jpegConsumed.run();}
            publish(resolver,files);success=true;return o;
        }catch(Exception|OutOfMemoryError failure){
            if(recipe && rawWritten){
                boolean kept=false;
                try{
                    ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.IS_PENDING,0);
                    kept=resolver.update(rawUri,v,null,null)==1;
                }catch(RuntimeException e){failure.addSuppressed(e);}
                if(kept){files.remove(rawUri);throw new IOException("DNG 已保存，JPEG 导出失败："+CameraEngine.reason(failure),failure);}
            }
            throw failure;
        } finally {
            if(bitmap!=null)bitmap.recycle();if(tmp!=null)tmp.delete();if(backup!=null)backup.delete();
            if(!success)for(Uri u:files)try{resolver.delete(u,null,null);}catch(RuntimeException ignored){}
        }
    }
}
