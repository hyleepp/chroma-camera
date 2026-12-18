package dev.local.fieldcamera;

import android.graphics.Rect;
import android.hardware.camera2.*;
import java.util.Locale;

final class LensReport {
    final String summary,detail,moduleId;
    final float opticalMm,physicalViewMm;
    LensReport(CameraCatalog.Lens l,float zoom,TotalCaptureResult result){
        float mainMm=l.equiv/l.base,target=l.targetMm(zoom);
        String id=l.logical?result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID):l.id;
        moduleId=id;
        LensOptics module=l.logical?l.modules.get(id):l.optical;
        CaptureResult physical=id==null?null:result.getPhysicalCameraResults().get(id);
        CaptureResult meta=physical!=null?physical:(l.parent==null?result:null);
        Float f=meta==null?null:meta.get(CaptureResult.LENS_FOCAL_LENGTH);
        opticalMm=f!=null && f>0 && module!=null?f*module.scale:0;
        float base=module==null?0:module.first();
        String role=base<=0?"镜头类型待确认":base<mainMm*.81f?"超广角":base>mainMm*1.45f?"长焦":"主摄";
        summary=id==null?"物理镜头未回报":role+" · ID "+id;
        StringBuilder d=new StringBuilder("目标等效 ").append(Math.round(target)).append(" mm\n").append(summary);
        if(f!=null && f>0)d.append(String.format(Locale.ROOT,"\n镜头实焦 %.2f mm",f));
        if(opticalMm>0)d.append(" · 光学视角约 ").append(Math.round(opticalMm)).append(" mm");
        CameraCharacteristics c=l.logical?l.children.get(id):l.c;
        Rect active=c==null?null:c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if(c!=null && meta!=null && android.os.Build.VERSION.SDK_INT>=31 &&
                Integer.valueOf(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION).equals(meta.get(CaptureResult.SENSOR_PIXEL_MODE))){
            Rect high=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION);if(high!=null)active=high;
        }
        boolean physicalCoords=physical!=null || !l.logical && l.parent==null;
        Rect crop=meta==null?null:meta.get(CaptureResult.SCALER_CROP_REGION);
        float cropFactor=0;
        if(physicalCoords && active!=null && crop!=null && crop.width()>0 && crop.height()>0)
            cropFactor=Math.min(active.width()/(float)crop.width(),active.height()/(float)crop.height());
        Float ratio=result.get(CaptureResult.CONTROL_ZOOM_RATIO);
        boolean completePhysicalZoom=physical!=null || !l.logical && l.parent==null;
        float localRatio=physical!=null || ratio==null?1f:ratio;
        physicalViewMm=completePhysicalZoom && cropFactor>0 && opticalMm>0?opticalMm*cropFactor*localRatio:0;
        d.append("\n").append(l.parent!=null?"指定物理输出":l.logical?"逻辑相机":"独立相机").append(" · 设备 ").append(l.deviceId());
        Float requested=result.getRequest().get(CaptureRequest.CONTROL_ZOOM_RATIO);
        if(requested!=null)d.append(String.format(Locale.ROOT," · 请求倍率 %.2f×",requested));
        if(cropFactor>0)d.append(String.format(Locale.ROOT,"\n物理裁切倍率约 %.2f×",cropFactor));
        if(physicalViewMm>0){
            d.append(" · 估算视角 ").append(Math.round(physicalViewMm)).append(" mm");
            if(Math.abs(physicalViewMm/target-1)>.10f)d.append("（与目标有偏差）");
        }else d.append("\n成片视角待核实");
        detail=d.toString();
    }
}
