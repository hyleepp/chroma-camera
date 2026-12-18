package dev.local.fieldcamera;

import android.hardware.camera2.CameraCharacteristics;
import android.util.SizeF;
import java.util.*;

/** Sensor focal lengths are millimeters on the actual lens. Navigation uses 35 mm equivalents. */
final class LensOptics {
    final float scale;
    final float[] focal;
    LensOptics(CameraCharacteristics c) {
        SizeF size=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        scale=size!=null && size.getWidth()>0 && size.getHeight()>0?(float)(Math.hypot(36,24)/Math.hypot(size.getWidth(),size.getHeight())):0;
        float[] values=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        TreeSet<Float> ordered=new TreeSet<>();
        if(values!=null)for(float f:values)if(Float.isFinite(f)&&f>0)ordered.add(f);
        focal=new float[ordered.size()];int i=0;for(float f:ordered)focal[i++]=f;
    }
    float first(){return focal.length==0?0:focal[0]*scale;}
    float last(){return focal.length==0?0:focal[focal.length-1]*scale;}
    float stop(float equivalent){
        if(focal.length==0 || scale<=0)return 0;
        float chosen=focal[0];
        for(float f:focal){if(f*scale>equivalent+.05f)break;chosen=f;}
        return chosen;
    }
}
