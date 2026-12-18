package dev.local.fieldcamera;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.Size;
import java.util.*;

/** Still streams are compatible only when both targets can use the same sensor pixel mode. */
final class PhotoSizes {
    final List<Size> standard,high,all,standardRaw,highRaw,raw;
    final Size balanced,defaultRaw,highBalanced;

    PhotoSizes(CameraCharacteristics camera,boolean allowMaximum){
        StreamConfigurationMap normal=camera.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        StreamConfigurationMap max=null;
        if(allowMaximum && Build.VERSION.SDK_INT>=31 &&
                CameraCatalog.has(camera,CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR))
            max=camera.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION);
        standard=sizes(normal,ImageFormat.JPEG);high=sizes(max,ImageFormat.JPEG);all=union(standard,high);
        boolean nativeRaw=CameraCatalog.has(camera,CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW);
        standardRaw=nativeRaw?sizes(normal,ImageFormat.RAW_SENSOR):Collections.emptyList();
        highRaw=nativeRaw&&!high.isEmpty()?sizes(max,ImageFormat.RAW_SENSOR):Collections.emptyList();
        raw=union(standardRaw,highRaw);
        Size[] regular=normal.getOutputSizes(ImageFormat.JPEG);
        Size fast=CameraCatalog.pick(regular,12582912,0);
        balanced=fast!=null?fast:CameraCatalog.pick(standard.toArray(new Size[0]),12582912,0);
        highBalanced=CameraCatalog.pick(high.toArray(new Size[0]),12582912,balanced==null?0:CameraCatalog.aspect(balanced));
        Size[] nativeDefault=nativeRaw?normal.getOutputSizes(ImageFormat.RAW_SENSOR):null;
        Size original=CameraCatalog.largest(nativeDefault);
        defaultRaw=original!=null?original:raw.isEmpty()?null:raw.get(0);
    }
    private static List<Size> sizes(StreamConfigurationMap map,int format){
        if(map==null)return Collections.emptyList();
        Size[] a=map.getOutputSizes(format),b=map.getHighResolutionOutputSizes(format);
        return union(a==null?Collections.emptyList():Arrays.asList(a),b==null?Collections.emptyList():Arrays.asList(b));
    }
    private static List<Size> union(List<Size> a,List<Size> b){
        Set<Size> values=new HashSet<>(a);values.addAll(b);ArrayList<Size> list=new ArrayList<>(values);
        list.sort(Comparator.comparingLong(CameraCatalog::area).thenComparingInt(Size::getWidth).reversed());return list;
    }
    List<Size> choices(Size dng){
        if(dng==null || standardRaw.contains(dng)&&highRaw.contains(dng))return all;
        return standardRaw.contains(dng)?standard:high;
    }
    boolean maximum(Size jpeg,Size dng){
        return !standard.contains(jpeg) || dng!=null&&!standardRaw.contains(dng);
    }
    Size defaultJpeg(Size dng){return dng==null || standardRaw.contains(dng)?balanced:highBalanced;}
    Size resolve(String saved,Size dng){
        return resolve(choices(dng),saved,defaultJpeg(dng));
    }
    static Size resolve(List<Size> sizes,String saved,Size fallback){
        for(Size s:sizes)if(s.toString().equals(saved))return s;
        return fallback;
    }
    Size bestForFrame(Size dng,float aspect,Set<Size> excluded){
        Size best=null;long bestArea=0;
        for(Size s:choices(dng)){
            if(excluded.contains(s))continue;
            Rect frame=PhotoStore.crop(s.getWidth(),s.getHeight(),aspect);
            long area=(long)frame.width()*frame.height();
            if(best==null || area>bestArea || area==bestArea && CameraCatalog.area(s)<CameraCatalog.area(best)){
                best=s;bestArea=area;
            }
        }
        return best;
    }
    String limitsLabel(Size dng,float aspect){
        Size best=bestForFrame(dng,aspect,Collections.emptySet());
        String limits="此镜头与格式上报的最高成片 "+frameLabel(best,aspect);
        if(dng!=null){
            Size jpegOnly=bestForFrame(null,aspect,Collections.emptySet());
            Rect a=PhotoStore.crop(best.getWidth(),best.getHeight(),aspect);
            Rect b=PhotoStore.crop(jpegOnly.getWidth(),jpegOnly.getHeight(),aspect);
            if((long)b.width()*b.height()>(long)a.width()*a.height())limits+="\n单拍 JPEG 上报的最高成片 "+frameLabel(jpegOnly,aspect);
        }
        return limits;
    }
    static String dimensions(Size size){return dimensions(size.getWidth(),size.getHeight());}
    static String frameLabel(Size size,float aspect){
        Rect frame=PhotoStore.crop(size.getWidth(),size.getHeight(),aspect);
        return dimensions(frame.width(),frame.height());
    }
    static String dimensions(int w,int h){
        return megapixels(w,h)+" · "+w+" × "+h;
    }
    static String megapixels(int w,int h){
        double mp=(long)w*h/1e6;return String.format(Locale.ROOT,mp<.1?"%.2f MP":"%.1f MP",mp);
    }
    static String cropLabel(Size size,float aspect){
        Rect r=PhotoStore.crop(size.getWidth(),size.getHeight(),aspect);
        return r.width()==size.getWidth() && r.height()==size.getHeight()?"":"\n画幅裁切后 "+dimensions(r.width(),r.height());
    }
}
