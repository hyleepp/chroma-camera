package dev.local.fieldcamera;

import android.hardware.camera2.*;
import android.os.Build;
import android.util.Range;
import java.util.List;
import java.util.Locale;

/** Per-device exposure controls shared by preview, AF triggers and still capture. Zero selects auto. */
final class ProExposure {
    Range<Integer> isoRange;
    Range<Long> timeRange;
    long maxFrame,time,meteredTime;
    int iso,meteredIso,wb=CaptureRequest.CONTROL_AWB_MODE_AUTO,metering;
    int[] whites,priorities;
    boolean manual,regions;
    private CaptureRequest.Key<Integer> priorityKey,temperatureKey;
    private CaptureResult.Key<Integer> temperatureResult;
    private KelvinCalibration calibration;
    Range<Integer> temperatureRange;
    int kelvin,meteredKelvin;
    // CameraMetadata.COLOR_CORRECTION_MODE_CCT, added in API 36.
    private static final int CCT=3;
    static final long PREVIEW_LIMIT=125_000_000L;

    @SuppressWarnings("unchecked")
    void lens(CameraCatalog.Lens lens){
        CameraCharacteristics c=lens.c;
        isoRange=c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        timeRange=c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        Long frame=c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION);
        maxFrame=frame==null?0:frame;
        List<CaptureRequest.Key<?>> keys=c.getAvailableCaptureRequestKeys();
        manual=CameraCatalog.has(c,CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
                && isoRange!=null && timeRange!=null && maxFrame>=timeRange.getLower()
                && keys.contains(CaptureRequest.SENSOR_SENSITIVITY) && keys.contains(CaptureRequest.SENSOR_EXPOSURE_TIME)
                && keys.contains(CaptureRequest.SENSOR_FRAME_DURATION);
        if(timeRange!=null && maxFrame>=timeRange.getLower())timeRange=new Range<>(timeRange.getLower(),Math.min(maxFrame,timeRange.getUpper()));
        whites=c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        Integer count=c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
        regions=count!=null && count>0 && keys.contains(CaptureRequest.CONTROL_AE_REGIONS);
        priorityKey=null;priorities=null;temperatureKey=null;temperatureResult=null;temperatureRange=null;calibration=null;
        int[] colorModes=null;
        if(Build.VERSION.SDK_INT>=36){
            // Match public API 36 keys from the device's advertised lists when running a newer OS.
            for(CaptureRequest.Key<?> k:keys){
                if(k.getName().equals("android.control.aePriorityMode"))priorityKey=(CaptureRequest.Key<Integer>)k;
                if(k.getName().equals("android.colorCorrection.colorTemperature"))temperatureKey=(CaptureRequest.Key<Integer>)k;
            }
            for(CameraCharacteristics.Key<?> k:c.getKeys()){
                if(k.getName().equals("android.control.aeAvailablePriorityModes"))priorities=c.get((CameraCharacteristics.Key<int[]>)k);
                if(k.getName().equals("android.colorCorrection.availableModes"))colorModes=c.get((CameraCharacteristics.Key<int[]>)k);
                if(k.getName().equals("android.colorCorrection.colorTemperatureRange"))temperatureRange=c.get((CameraCharacteristics.Key<Range<Integer>>)k);
            }
            for(CaptureResult.Key<?> k:c.getAvailableCaptureResultKeys())
                if(k.getName().equals("android.colorCorrection.colorTemperature"))temperatureResult=(CaptureResult.Key<Integer>)k;
            if(temperatureKey==null || !has(colorModes,CCT) || !has(whites,CaptureRequest.CONTROL_AWB_MODE_OFF)
                    || !keys.contains(CaptureRequest.COLOR_CORRECTION_MODE) || !keys.contains(CaptureRequest.CONTROL_AWB_MODE))
                temperatureRange=null;
        }
        if(temperatureRange==null && has(whites,CaptureRequest.CONTROL_AWB_MODE_OFF)
                && CameraCatalog.has(c,CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
                && (colorModes==null || has(colorModes,CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX))
                && keys.contains(CaptureRequest.CONTROL_AWB_MODE) && keys.contains(CaptureRequest.COLOR_CORRECTION_MODE)
                && keys.contains(CaptureRequest.COLOR_CORRECTION_GAINS) && keys.contains(CaptureRequest.COLOR_CORRECTION_TRANSFORM)){
            calibration=KelvinCalibration.from(c);
            if(calibration!=null)temperatureRange=calibration.range;
        }
        kelvin=temperatureRange==null || kelvin==0?0:temperatureRange.clamp(kelvin);
        if(kelvin>0 && calibration!=null && !calibration.set(kelvin))kelvin=0;
        if(!manual && !hasPriority(1))iso=0;
        if(!manual && !hasPriority(2))time=0;
        if(iso!=0)iso=isoRange.clamp(iso);
        if(time!=0)time=timeRange.clamp(time);
        if(iso!=0 && time!=0 && !manual){iso=0;time=0;}
        if(iso!=0 && time==0 && !hasPriority(1) || time!=0 && iso==0 && !hasPriority(2)){iso=0;time=0;}
        if(!has(whites,wb))wb=CaptureRequest.CONTROL_AWB_MODE_AUTO;
        if(!regions)metering=0;
        clearReading();
    }
    static boolean has(int[] modes,int mode){if(modes!=null)for(int item:modes)if(item==mode)return true;return false;}
    boolean hasPriority(int mode){return priorityKey!=null && isoRange!=null && timeRange!=null && has(priorities,mode);}
    boolean canSet(boolean sensitivity){return manual || hasPriority(sensitivity?1:2);}
    boolean fixed(){return iso!=0 && time!=0;}
    void clearReading(){meteredIso=0;meteredTime=0;meteredKelvin=0;}
    void read(CaptureResult r){
        Integer i=r.get(CaptureResult.SENSOR_SENSITIVITY);Long t=r.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        if(i!=null && i>0)meteredIso=i;
        if(t!=null && t>0)meteredTime=t;
        if(temperatureResult!=null && Integer.valueOf(CaptureRequest.CONTROL_AWB_MODE_AUTO).equals(r.get(CaptureResult.CONTROL_AWB_MODE))){
            Integer k=r.get(temperatureResult);if(k!=null && temperatureRange!=null && temperatureRange.contains(k))meteredKelvin=k;
        }
    }
    // If the HAL has no priority mode, both manual values must be supplied. Take the partner from AE.
    boolean choose(boolean sensitivity,long value){
        if(!canSet(sensitivity))return false;
        int nextIso=sensitivity?(value==0?0:isoRange.clamp((int)value)):iso;
        long nextTime=sensitivity?time:(value==0?0:timeRange.clamp(value));
        if(!manual && value!=0){if(sensitivity)nextTime=0;else nextIso=0;}
        if(nextIso!=0 && nextTime==0 && !hasPriority(1)){
            if(value==0)nextIso=0;
            else if(meteredTime>0)nextTime=timeRange.clamp(meteredTime);
            else return false;
        }
        if(nextTime!=0 && nextIso==0 && !hasPriority(2)){
            if(value==0)nextTime=0;
            else if(meteredIso>0)nextIso=isoRange.clamp(meteredIso);
            else return false;
        }
        iso=nextIso;time=nextTime;return true;
    }
    void apply(CaptureRequest.Builder b,boolean preview,int previewFps){
        if(kelvin>0 && temperatureRange!=null){
            b.set(CaptureRequest.CONTROL_AWB_MODE,CaptureRequest.CONTROL_AWB_MODE_OFF);
            if(calibration!=null){
                b.set(CaptureRequest.COLOR_CORRECTION_MODE,CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS,calibration.gains);
                b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM,calibration.transform);
            }else{
                b.set(CaptureRequest.COLOR_CORRECTION_MODE,CCT);b.set(temperatureKey,kelvin);
            }
        }else if(has(whites,wb))b.set(CaptureRequest.CONTROL_AWB_MODE,wb);
        if(iso==0 && time==0)return;
        long duration=time==0?0:preview?timeRange.clamp(Math.min(time,PREVIEW_LIMIT)):time;
        if(fixed()){
            int sensitivity=iso;
            if(duration<time)sensitivity=isoRange.clamp((int)Math.min(Integer.MAX_VALUE,Math.round(iso*(time/(double)duration))));
            b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,duration);
            b.set(CaptureRequest.SENSOR_SENSITIVITY,sensitivity);
            long cadence=preview?1_000_000_000L/previewFps:duration;
            b.set(CaptureRequest.SENSOR_FRAME_DURATION,Math.min(maxFrame,Math.max(cadence,duration)));
        }else{
            b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_ON);
            b.set(priorityKey,iso!=0?1:2);
            if(iso!=0)b.set(CaptureRequest.SENSOR_SENSITIVITY,iso);
            else b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,duration);
        }
    }
    static String shutter(long ns){
        if(ns<=0)return "自动";
        if(ns<375_000_000L)return "1/"+Math.round(1e9/ns);
        if(ns==500_000_000L)return "1/2";
        return String.format(Locale.ROOT,"%.2f",ns/1e9).replaceAll("0+$","").replaceAll("\\.$","")+" s";
    }
    int whiteValue(){
        WhiteLight preset=WhiteLight.mode(wb);
        return kelvin>0?kelvin:preset!=null?preset.k:0;
    }
    boolean chooseWhite(int k){
        if(k==0){
            if(!has(whites,CaptureRequest.CONTROL_AWB_MODE_AUTO))return false;
            wb=CaptureRequest.CONTROL_AWB_MODE_AUTO;
        }else if(temperatureRange!=null && temperatureRange.contains(k)){
            if(calibration!=null && !calibration.set(k))return false;
            wb=CaptureRequest.CONTROL_AWB_MODE_AUTO;kelvin=k;return true;
        }else{
            WhiteLight preset=WhiteLight.at(k);
            if(preset==null||!has(whites,preset.mode))return false;
            wb=preset.mode;
        }
        kelvin=0;return true;
    }
}
