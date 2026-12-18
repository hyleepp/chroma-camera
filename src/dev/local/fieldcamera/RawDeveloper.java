package dev.local.fieldcamera;

import android.app.ActivityManager;
import android.content.*;
import android.graphics.*;
import android.hardware.camera2.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.ByteBuffer;

/** JNI is loaded only for XMP presets. Other looks keep their existing preview and export paths. */
final class RawDeveloper {
    private static class Library {
        static final boolean loaded=load();
        private static boolean load(){try{System.loadLibrary("chromaraw");return true;}catch(UnsatisfiedLinkError e){return false;}}
    }
    static float[] preview(XmpPreset preset,int edge)throws IOException{
        if(!Library.loaded)throw new IOException("此处理器未提供本地 RAW 引擎");
        XmpRgbTable profile=preset.profile;
        return bake(preset.parameters,preset.curves,edge,profile==null?null:profile.nodes,profile==null?0:profile.edge);
    }
    private static native float[] bake(float[] params,float[] curves,int edge,ByteBuffer profile,int size)throws IOException;
    static native void finishProof(Bitmap image,float[] finish)throws IOException;
    static native void bakeRaw(ByteBuffer table,float[] params,float[] curves,ByteBuffer profile,int size)throws IOException;
    private static native Bitmap renderLinear(int fd,ByteBuffer table,float exposureEV,float[] finish,float[] crop,int w,int h,long budget,
                                              int[] reference,float[] report)throws IOException;
    private static Bitmap renderDng(int fd,float[] params,float[] curves,float[] finish,float[] crop,int w,int h,long budget,
                                     int[] reference,float[] report)throws IOException{
        if(!Library.loaded)throw new IOException("本机未加载 RAW 引擎");
        return renderLinear(fd,RawLookCache.obtain(null,params,curves,null),params[0],finish,crop,w,h,budget,reference,report);
    }
    // Standalone development for DNGs without the original camera JPEG.
    private static Bitmap render(int fd,float[] params,float[] curves,float[] finish,float[] crop,int w,int h,long budget)throws IOException{
        return renderDng(fd,params,curves,finish,crop,w,h,budget,null,null);
    }
    static final class Result {
        final Bitmap bitmap;
        final String source;
        Result(Bitmap bitmap,float[] report){
            this.bitmap=bitmap;
            source=(report[1]>0?"同帧 JPEG 亮度匹配":"DNG 基础显影")
                    +"\n"+(report[2]>0?"DNG 矩阵":"LibRaw 色彩转换")+" · 线性 sRGB → Log → 65³ LUT";
        }
    }
    // Read just the photographed region of the ungraded camera JPEG on the
    // export thread. The companion may be rotated relative to the DNG.
    private static int[] referencePixels(File jpeg,Rect frame){
        BitmapRegionDecoder decoder=null;Bitmap small=null;
        try{
            BitmapFactory.Options opt=new BitmapFactory.Options();
            opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
            opt.inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB);
            int edge=Math.max(frame.width(),frame.height());
            opt.inSampleSize=1;
            while(edge>256*opt.inSampleSize)opt.inSampleSize*=2;
            decoder=BitmapRegionDecoder.newInstance(jpeg.getAbsolutePath(),false);
            if(decoder==null)return null;
            small=decoder.decodeRegion(frame,opt);
            if(small==null)return null;
            int w=small.getWidth(),h=small.getHeight();
            int[] pixels=new int[w*h];
            small.getPixels(pixels,0,w,0,0,w,h);
            return pixels;
        }catch(IOException|RuntimeException e){
            android.util.Log.w("ChromaRAW","Camera metering thumbnail unavailable",e);
            return null;
        }finally{
            if(small!=null)small.recycle();
            if(decoder!=null)decoder.recycle();
        }
    }
    private static Bitmap bitmap(int w,int h){return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);}
    static Result develop(Context ctx,Uri dng,XmpPreset preset,CaptureResult result,CameraCharacteristics c,int w,int h,
                          int jpegWidth,int jpegHeight,File jpeg,Rect frame)throws IOException{
        if(!Library.loaded)throw new IOException("本机未加载 RAW 引擎");
        Rect active=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if(Build.VERSION.SDK_INT>=31 && Integer.valueOf(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION).equals(result.get(CaptureResult.SENSOR_PIXEL_MODE))){
            Rect high=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION);if(high!=null)active=high;
        }
        Rect crop=result.get(CaptureResult.SCALER_CROP_REGION);Float zoom=result.get(CaptureResult.CONTROL_ZOOM_RATIO);
        float[] box={0,0,1,1};
        if(crop!=null && active!=null && !active.isEmpty() && !crop.isEmpty()){
            box[0]=(crop.left-active.left)/(float)active.width();box[1]=(crop.top-active.top)/(float)active.height();
            box[2]=(crop.right-active.left)/(float)active.width();box[3]=(crop.bottom-active.top)/(float)active.height();
        }
        if(zoom!=null && zoom>1)for(int i=0;i<4;i++)box[i]=.5f+(box[i]-.5f)/zoom;
        if(active!=null && !active.isEmpty()){
            float aspect=Math.max(jpegWidth,jpegHeight)/(float)Math.min(jpegWidth,jpegHeight);
            fitStream(box,active.width(),active.height(),active.width()>=active.height()?aspect:1/aspect);
        }
        int[] reference=referencePixels(jpeg,frame);
        ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
        ctx.getSystemService(ActivityManager.class).getMemoryInfo(mem);
        try(ParcelFileDescriptor file=ctx.getContentResolver().openFileDescriptor(dng,"r")){
            if(file==null)throw new IOException("无法打开 DNG");
            float[] report=new float[3];
            ByteBuffer look=RawLookCache.obtain(ctx.getCacheDir(),preset);
            Bitmap bitmap=renderLinear(file.getFd(),look,preset.parameters[0],preset.finish,box,w,h,
                    Math.min(1800L<<20,(mem.availMem-mem.threshold)*2/3),reference,report);
            return new Result(bitmap,report);
        }
    }
    // The HAL first crops to the JPEG stream aspect. The photographer's composition is inside that window.
    static void fitStream(float[] box,int width,int height,float aspect){
        float spanX=box[2]-box[0],spanY=box[3]-box[1];
        if(spanX*width>spanY*height*aspect){
            float trim=(spanX-spanY*height*aspect/width)*.5f;box[0]+=trim;box[2]-=trim;
        }else{
            float trim=(spanY-spanX*width/aspect/height)*.5f;box[1]+=trim;box[3]-=trim;
        }
    }
}
