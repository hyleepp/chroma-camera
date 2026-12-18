package dev.local.fieldcamera;

import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.*;
import android.view.SurfaceHolder;
import java.util.*;

final class CameraCatalog {
    static final class Lens {
        final String id; final CameraCharacteristics c; final float equiv,lo,hi; final boolean logical,texturePreview;
        final Lens parent;
        final Range<Integer>[] advertisedFps,sessionFps;
        final LensOptics optical;
        final Map<String,CameraCharacteristics> children=new LinkedHashMap<>();
        final Map<String,LensOptics> modules=new LinkedHashMap<>();
        final List<CaptureRequest.Key<?>> physicalKeys;
        final int faceDetect;
        final boolean focalControl,facePriority,physicalCrop,physicalZoom,zsl;
        boolean rejectJpeg,rejectRaw,preferNativePreviewSize;
        Size liveSize(){return preferNativePreviewSize?preview:gradedPreview;}
        final PhotoSizes pixels;
        final Size jpeg,preview,gradedPreview,raw; float base;
        final float focusLimit,evStep;
        final Range<Integer> evRange;
        Lens(CameraManager m,String id,CameraCharacteristics c,Lens parent) {
            this.id=id;this.c=c;this.parent=parent;optical=new LensOptics(c);
            advertisedFps=c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if(parent!=null && parent.advertisedFps!=null && advertisedFps!=null){
                List<Range<Integer>> common=new ArrayList<>(Arrays.asList(parent.advertisedFps));
                common.retainAll(Arrays.asList(advertisedFps));
                sessionFps=common.isEmpty()?parent.advertisedFps:common.toArray(Arrays.copyOf(advertisedFps,0));
            }else sessionFps=parent==null?advertisedFps:parent.advertisedFps;
            zsl=(parent==null?c:parent.c).getAvailableCaptureRequestKeys().contains(CaptureRequest.CONTROL_ENABLE_ZSL);
            List<CaptureRequest.Key<?>> keys=parent==null?null:parent.c.getAvailablePhysicalCameraRequestKeys();
            physicalKeys=keys==null?Collections.emptyList():keys;
            focalControl=optical.focal.length>1 && optical.scale>0 && c.getAvailableCaptureRequestKeys().contains(CaptureRequest.LENS_FOCAL_LENGTH)
                    && (parent==null || physicalKeys.contains(CaptureRequest.LENS_FOCAL_LENGTH));
            facePriority=offersFacePriority(c) && (parent==null || offersFacePriority(parent.c));
            CameraCharacteristics owner=parent==null?c:parent.c;
            int[] detectModes=owner.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES);
            Integer count=owner.get(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT);
            int detection=CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF;
            if(count!=null && count>0 && detectModes!=null && owner.getAvailableCaptureRequestKeys().contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE)
                    && owner.getAvailableCaptureResultKeys().contains(CaptureResult.STATISTICS_FACES)){
                for(int mode:detectModes){
                    if(mode==CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE){detection=mode;break;}
                    if(mode==CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL)detection=mode;
                }
            }
            faceDetect=detection;
            Float focus=c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            int[] af=c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            boolean manual=false;
            if(af!=null)for(int mode:af)if(mode==CaptureRequest.CONTROL_AF_MODE_OFF)manual=true;
            focusLimit=manual && focus!=null && c.getAvailableCaptureRequestKeys().contains(CaptureRequest.LENS_FOCUS_DISTANCE)?focus:0;
            Rational step=c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            evStep=step==null?0:step.floatValue();
            evRange=c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            Range<Float> zoom=c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            physicalCrop=physicalKeys.contains(CaptureRequest.SCALER_CROP_REGION);
            physicalZoom=zoom!=null && physicalKeys.contains(CaptureRequest.CONTROL_ZOOM_RATIO);
            Float max=c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            lo=parent!=null||zoom==null?1:zoom.getLower();hi=parent!=null||zoom==null?(max==null?1:max):zoom.getUpper();
            logical=parent==null && has(c,CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA);
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            pixels=new PhotoSizes(c,parent==null || android.os.Build.VERSION.SDK_INT>=31 &&
                    physicalKeys.contains(CaptureRequest.SENSOR_PIXEL_MODE) && parent.c.getAvailableCaptureRequestKeys().contains(CaptureRequest.SENSOR_PIXEL_MODE));
            jpeg=pixels.balanced;
            Size[] nativeSizes=map.getOutputSizes(SurfaceHolder.class);
            Size[] textures=map.getOutputSizes(android.graphics.SurfaceTexture.class);
            ArrayList<Size> shared=new ArrayList<>();
            if(nativeSizes!=null && textures!=null){
                List<Size> textureSizes=Arrays.asList(textures);
                for(Size size:nativeSizes)if(textureSizes.contains(size))shared.add(size);
            }
            texturePreview=!shared.isEmpty();
            Size[] candidates=texturePreview?shared.toArray(new Size[0]):nativeSizes;
            Size preferred=pick(candidates,1280*720,jpeg==null?4f/3:aspect(jpeg));
            preview=fastPreview(map,preferred,candidates);
            gradedPreview=fastPreview(map,gradedSize(preview,shared),shared.toArray(new Size[0]));
            raw=pixels.defaultRaw;
            float reference=optical.first()>0?optical.first():24f,matched=0;
            boolean ambiguous=false;
            if(logical) for(String phys:c.getPhysicalCameraIds()) try {
                CameraCharacteristics ch=m.getCameraCharacteristics(phys);
                children.put(phys,ch);LensOptics child=new LensOptics(ch);modules.put(phys,child);
                SizeF size=ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                if(size==null||child.first()<=0)continue;
                float mm=child.first();
                // Logical metadata may list several focal lengths from differently sized sensors.
                if(size.equals(c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)) &&
                        Objects.equals(ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE),c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE))){
                    if(matched!=0 && Math.abs(matched-mm)>.1f)ambiguous=true;
                    matched=mm;
                }
            } catch(Exception ignored) { }
            equiv=matched>0&&!ambiguous?matched:reference;
        }
        private static boolean offersFacePriority(CameraCharacteristics c){
            List<CaptureRequest.Key<?>> keys=c.getAvailableCaptureRequestKeys();
            if(!keys.contains(CaptureRequest.CONTROL_SCENE_MODE) || !keys.contains(CaptureRequest.CONTROL_MODE))return false;
            int[] scenes=c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES);
            int[] control=c.get(CameraCharacteristics.CONTROL_AVAILABLE_MODES);
            int[] af=c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            return hasMode(scenes,CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY)
                    && hasMode(control,CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
                    && (hasMode(af,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) || hasMode(af,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO));
        }
        private static boolean hasMode(int[] modes,int value){
            if(modes!=null)for(int mode:modes)if(mode==value)return true;
            return false;
        }
        boolean explicitFocal(){return !logical&&focalControl;}
        String deviceId(){return parent==null?id:parent.id;}
        float reach(){return base*hi*(explicitFocal()?optical.last()/equiv:1);}
        boolean halIntermediate(float z){
            if(parent!=null || !explicitFocal() || c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)==null)return false;
            float target=targetMm(z);
            return z/base<=hi && z/base>=lo && target<optical.last() && target>optical.first()
                    && Math.abs(target-optical.stop(target)*optical.scale)>.05f;
        }
        boolean covers(float z){
            if(z<base*lo-.0005f || z>reach()+.0005f)return false;
            return !explicitFocal() || halIntermediate(z) || residual(z)<=hi+.0005f;
        }
        float opticalBase(float targetMm,boolean raw){
            if(!logical)return explicitFocal()?optical.stop(targetMm)*optical.scale:equiv;
            float best=equiv<=targetMm+.05f?equiv:0;
            if(!raw)for(LensOptics m:modules.values())
                for(float f:m.focal){float mm=f*m.scale;if(mm<=targetMm+.05f)best=Math.max(best,mm);}
            return best>0?best:equiv;
        }
        float targetMm(float z){return z*equiv/base;}
        float residual(float z){return Math.max(1f,targetMm(z)/opticalBase(targetMm(z),false));}
        float ownerZoom(float z){
            // setPhysicalCameraId already selects the module. Apply any remaining crop exactly once.
            if(parent!=null)return physicalCrop||physicalZoom?1f:residual(z);
            if(explicitFocal()&&!halIntermediate(z))return 1f;
            return z/base;
        }
    }
    final ArrayList<Lens> all=new ArrayList<>();
    // Labels are full-frame equivalent millimeters. Keep the exact native zoom for rounded lens labels.
    final NavigableMap<Integer,Float> focalStops=new TreeMap<>();
    final Set<Integer> defaultStops=new TreeSet<>();
    final Lens main;
    final float min,max;
    private final boolean xiaomiTele;
    private Lens preferredPhysical;
    private float preferredZoom;
    CameraCatalog(CameraManager manager) throws CameraAccessException {
        xiaomiTele="Xiaomi".equalsIgnoreCase(android.os.Build.MANUFACTURER) && "nezha".equalsIgnoreCase(android.os.Build.DEVICE);
        for(String id:manager.getCameraIdList()) try {
            CameraCharacteristics c=manager.getCameraCharacteristics(id);
            if(!Objects.equals(c.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_BACK) ||
                    c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)==null) continue;
            Lens l=new Lens(manager,id,c,null);
            if(l.jpeg!=null && l.preview!=null) all.add(l);
        } catch(IllegalArgumentException ignored) { }
        if(all.isEmpty()) throw new IllegalStateException("Camera2 未提供可拍照的后置相机");
        Lens best=all.get(0);
        for(Lens l:all) if(mainScore(l)<mainScore(best)) best=l;
        main=best;
        Set<String> direct=new HashSet<>();for(Lens l:all)direct.add(l.id);
        for(Lens parent:new ArrayList<>(all))for(Map.Entry<String,CameraCharacteristics> child:parent.children.entrySet())try{
            if(direct.contains(child.getKey()) || child.getValue().get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)==null)continue;
            Lens l=new Lens(manager,child.getKey(),child.getValue(),parent);
            if(l.jpeg!=null&&l.preview!=null&&l.optical.first()>0)all.add(l);
        }catch(IllegalArgumentException ignored){}
        float low=1,high=1;
        for(Lens l:all) {
            l.base=l.equiv/main.equiv;low=Math.min(low,l.base*l.lo);high=Math.max(high,l.reach());
        }
        min=low;max=high;
        for(Lens l:all){
            addNative(l,l.base*l.lo);
            addNative(l,l.base);
            if(l.explicitFocal())addNative(l,l.optical.last()/main.equiv);
            for(LensOptics m:l.modules.values())if(m.first()>0){
                addNative(l,m.first()/main.equiv);addNative(l,m.last()/main.equiv);
            }
        }
        addNative(main,1);
        for(int mm:new int[]{14,16,18,20,21,23,24,28,35,40,50,70,75,85,90,100,105,120,135,180,200,300,400}){
            float z=mm/main.equiv;
            if(choose(z,false)!=null)focalStops.putIfAbsent(mm,z);
        }
        defaultStops.add(millimeters(1));
        if(min<.85f)defaultStops.add(millimeters(min));
        for(int mm:new int[]{35,75,100})
            if(focalStops.containsKey(mm))defaultStops.add(mm);
        if(defaultStops.size()<5 && focalStops.containsKey(50))defaultStops.add(50);
    }
    private void addNative(Lens lens,float z){
        if(!lens.covers(z))return;
        int mm=millimeters(z);
        focalStops.put(mm,z);
    }
    int millimeters(float z){return Math.max(1,Math.round(main.equiv*z));}
    String focalText(float z){return millimeters(z)+" mm";}
    private static double mainScore(Lens l){return Math.abs(Math.log(l.equiv/24f))-(l.logical?.4:0);}
    // The HAL can drive continuous optics with zoomRatio even when it lists only a few focal stops.
    // A known mechanical range is a routing hint, never a claim about the result of an exposure.
    private boolean systemZoomBand(Lens l,float mm){
        if(!l.logical || l.c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)==null)return false;
        if(xiaomiTele && mm>=74.5f && mm<=100.5f && Math.abs(l.equiv-main.equiv)<1){
            for(LensOptics m:l.modules.values())if(Math.abs(m.first()-75)<2)return true;
        }
        for(LensOptics m:l.modules.values())
            if(m.focal.length>1 && m.first()>0 && mm>=m.first()-.05f && mm<=m.last()+.05f)return true;
        return false;
    }
    Lens choose(float z,boolean raw){return best(z,raw,false);}
    private Lens best(float z,boolean raw,boolean physicalOnly){
        float mm=main.equiv*z;Lens best=null;double bestScore=Double.MAX_VALUE;
        for(Lens l:all){
            if(!l.covers(z) || (raw?(l.raw==null||l.rejectRaw):l.rejectJpeg) || (physicalOnly && l.logical))continue;
            boolean band=!raw && systemZoomBand(l,mm);
            float optical=l.opticalBase(mm,raw);
            // Rank magnification after optics first. At a tie stay in the logical preview when it
            // represents the main imager, but prefer a named physical module for a different imager.
            double score=band?0:Math.abs(Math.log(mm/optical));
            if(l.logical && (band || Math.abs(optical-l.equiv)<.1f))score-=.003;
            if(!l.logical){
                score-=l.parent==null?.002:.001;
                // A named native tele stop needs no digital zoom and has a directly verifiable field of view.
                if(l.optical.first()>0 && l.equiv>main.equiv*1.45f && Math.abs(optical-mm)<=.51f)score-=.025;
            }
            if(!raw && !physicalOnly && l==preferredPhysical && z==preferredZoom)score-=.6;
            if(score<bestScore){bestScore=score;best=l;}
        }
        return best;
    }
    boolean preferMeasuredAlternative(Lens current,float z,LensReport report){
        float actualOpticalMm=report.opticalMm;
        if(!current.logical || actualOpticalMm<=0)return false;
        Lens explicit=best(z,false,true);
        if(explicit==null)return false;
        float wanted=main.equiv*z,alternative=explicit.opticalBase(wanted,false);
        boolean overcropped=report.physicalViewMm>wanted*1.15f && Math.abs(alternative-wanted)<=.51f;
        if(overcropped || alternative>actualOpticalMm*1.07f && alternative<=wanted+.1f){
            preferredPhysical=explicit;preferredZoom=z;return choose(z,false)!=current;
        }
        return false;
    }
    static boolean has(CameraCharacteristics c,int cap) {
        int[] caps=c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if(caps!=null)for(int x:caps)if(x==cap)return true;return false;
    }
    static long area(Size s){return (long)s.getWidth()*s.getHeight();}
    static float aspect(Size s){return (float)Math.max(s.getWidth(),s.getHeight())/Math.min(s.getWidth(),s.getHeight());}
    static Size largest(Size[] sizes){
        Size best=null;
        if(sizes!=null) for(Size s:sizes) if(best==null||area(s)>area(best))best=s;
        return best;
    }
    static Size pick(Size[] sizes,long budget,float ratio){
        if(sizes==null||sizes.length==0)return null;
        Size best=sizes[0];double score=Double.MAX_VALUE;
        for(Size s:sizes){
            long a=area(s);
            double cost=Math.abs(Math.log((double)a/budget))+(a>budget?10:0);
            if(ratio>0)cost+=8*Math.abs(Math.log(aspect(s)/ratio));
            if(cost<score){score=cost;best=s;}
        }
        return best;
    }
    // Keep the sensor crop and focus coordinates identical when switching preview paths.
    static Size gradedSize(Size nativeSize,List<Size> supported){
        if(nativeSize==null)return null;
        Size best=nativeSize;
        for(Size size:supported){
            if((long)size.getWidth()*nativeSize.getHeight()!=(long)size.getHeight()*nativeSize.getWidth())continue;
            int longest=Math.max(size.getWidth(),size.getHeight());
            if(area(size)>area(nativeSize) || longest>960 || longest<640)continue;
            if(Math.max(best.getWidth(),best.getHeight())>960 || area(size)>area(best))best=size;
        }
        return best;
    }
    private static Size fastPreview(StreamConfigurationMap map,Size preferred,Size[] choices){
        if(preferred==null || duration(map,ImageFormat.PRIVATE,preferred)<=16_900_000L)return preferred;
        Size best=null;
        for(Size size:choices){
            if((long)size.getWidth()*preferred.getHeight()!=(long)size.getHeight()*preferred.getWidth()
                    || area(size)>area(preferred) || Math.max(size.getWidth(),size.getHeight())<640)continue;
            long ns=duration(map,ImageFormat.PRIVATE,size);
            if(ns>0 && ns<=16_900_000L && (best==null || area(size)>area(best)))best=size;
        }
        return best==null?preferred:best;
    }
    private static long duration(StreamConfigurationMap map,int format,Size size){
        if(map==null || size==null)return 0;
        try{return map.getOutputMinFrameDuration(format,size);}
        catch(IllegalArgumentException ignored){return 0;}
    }
    static int streamCeiling(Lens lens,Size view,Size jpeg,Size raw){
        StreamConfigurationMap normal=lens.c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        StreamConfigurationMap still=normal;
        if(android.os.Build.VERSION.SDK_INT>=31 && lens.pixels.maximum(jpeg,raw))
            still=lens.c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION);
        long ns=Math.max(duration(normal,ImageFormat.PRIVATE,view),
                Math.max(duration(still,ImageFormat.JPEG,jpeg),duration(still,ImageFormat.RAW_SENSOR,raw)));
        return ns>0?Math.max(1,(int)Math.round(1_000_000_000d/ns)):0;
    }
    // Prefer a fixed cadence at the highest reachable target for this output combination.
    static Range<Integer> fps(Range<Integer>[] ranges,int goal,int streamLimit){
        if(ranges==null)return null;
        int ceiling=streamLimit>0?Math.max(30,streamLimit):goal;
        int target=Math.min(goal,ceiling);
        Range<Integer> best=null;
        for(Range<Integer> candidate:ranges){
            if(best==null || betterFps(candidate,best,goal,target,ceiling))best=candidate;
        }
        return best;
    }
    static Range<Integer> variableAt(Range<Integer>[] ranges,int upper){
        Range<Integer> best=null;
        if(ranges!=null)for(Range<Integer> r:ranges)
            if(r.getUpper()==upper && r.getLower()<upper && (best==null || r.getLower()>best.getLower()))best=r;
        return best;
    }
    private static boolean betterFps(Range<Integer> candidate,Range<Integer> best,int goal,int target,int ceiling){
        int a=candidate.getUpper(),b=best.getUpper();
        if(a!=b){
            if(a>goal || b>goal)return a<b;
            int missA=target-Math.min(ceiling,a),missB=target-Math.min(ceiling,b);
            if(missA!=missB)return missA<missB;
            return a<b;
        }
        int floor=target;
        return Math.abs(candidate.getLower()-floor)<Math.abs(best.getLower()-floor);
    }
}
