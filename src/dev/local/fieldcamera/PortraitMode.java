package dev.local.fieldcamera;

import android.annotation.TargetApi;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.util.*;
import java.util.concurrent.Executor;

/** A vendor BOKEH session on a public camera ID. Ordinary RAW/physical sessions are kept separate. */
@TargetApi(31)
final class PortraitMode {
    private static final int TYPE=CameraExtensionCharacteristics.EXTENSION_BOKEH;
    final CameraCatalog.Lens lens;
    final Size preview,jpeg;
    final float zoomRatio;
    final boolean adjustable;
    private final Set<CaptureRequest.Key> keys;
    private final Rect activeArray;
    final boolean focusRegion,focusTrigger;
    private int[] afModes;
    private boolean reportsFocus,triggerRejected;
    private FocusAttempt focus;
    private CameraExtensionSession session;
    private Surface previewTarget;
    private Executor executor;
    boolean faceWanted=true;
    private boolean reportsFaces,faceRequestRejected;
    private long nextFacesAt;
    private Listener previewListener;
    private final CameraExtensionSession.ExtensionCaptureCallback frames=new CameraExtensionSession.ExtensionCaptureCallback(){
        @Override public void onCaptureResultAvailable(CameraExtensionSession s,CaptureRequest r,TotalCaptureResult result){
            if(s!=session || focus!=null || !faceWanted || !reportsFaces || previewListener==null)return;
            long now=android.os.SystemClock.uptimeMillis();if(now<nextFacesAt)return;
            nextFacesAt=now+100;
            Face[] boxes=result.get(CaptureResult.STATISTICS_FACES);
            Rect crop=result.get(CaptureResult.SCALER_CROP_REGION);
            previewListener.faces(CameraEngine.faceBoxes(boxes,crop==null?activeArray:crop));
        }
    };
    private volatile int generation;
    int strength;
    private PortraitMode(CameraCatalog.Lens lens,Size preview,Size jpeg,Set<CaptureRequest.Key> keys,float zoomRatio){
        this.lens=lens;this.preview=preview;this.jpeg=jpeg;this.keys=keys;this.zoomRatio=zoomRatio;
        activeArray=lens.c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        afModes=lens.c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        focusRegion=activeArray!=null && !activeArray.isEmpty() && keys.contains(CaptureRequest.CONTROL_AF_REGIONS);
        focusTrigger=keys.contains(CaptureRequest.CONTROL_AF_TRIGGER);
        adjustable=Build.VERSION.SDK_INT>=34 && keys.contains(CaptureRequest.EXTENSION_STRENGTH);
    }
    // Query vendor services once per camera, never once per aperture toggle. Only immutable
    // capabilities are cached. Focus, capture callbacks and extension sessions are per use.
    static final class Options {
        final CameraCatalog.Lens lens;
        final List<Size> previews,photos;
        final Set<CaptureRequest.Key> keys;
        final Range<Float> zoom;
        final boolean reportsFocus,reportsFaces;
        final int[] modes;

        Options(CameraCatalog.Lens lens,CameraExtensionCharacteristics c) throws CameraAccessException {
            this.lens=lens;
            previews=c.getExtensionSupportedSizes(TYPE,SurfaceTexture.class);
            photos=c.getExtensionSupportedSizes(TYPE,ImageFormat.JPEG);
            keys=Build.VERSION.SDK_INT>=33?c.getAvailableCaptureRequestKeys(TYPE):Collections.emptySet();
            Set<CaptureResult.Key> results=Build.VERSION.SDK_INT>=33?c.getAvailableCaptureResultKeys(TYPE):Collections.emptySet();
            reportsFocus=results.contains(CaptureResult.CONTROL_AF_STATE);
            reportsFaces=results.contains(CaptureResult.STATISTICS_FACES);
            Set<CameraCharacteristics.Key> available=Build.VERSION.SDK_INT>=35?c.getKeys(TYPE):Collections.emptySet();
            Range<Float> range=lens.c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if(available.contains(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)){
                Range<Float> ext=c.get(TYPE,CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                if(ext!=null)range=ext;
            }
            zoom=keys.contains(CaptureRequest.CONTROL_ZOOM_RATIO)?range:null;
            modes=available.contains(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    ?c.get(TYPE,CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES):null;
        }
    }
    static List<Options> discover(CameraManager manager,List<CameraCatalog.Lens> lenses){
        List<Options> options=new ArrayList<>();
        Exception error=null;
        for(CameraCatalog.Lens lens:lenses){
            if(lens.parent!=null)continue;
            try{
                CameraExtensionCharacteristics c=manager.getCameraExtensionCharacteristics(lens.id);
                if(!c.getSupportedExtensions().contains(TYPE))continue;
                Options entry=new Options(lens,c);
                if(!entry.previews.isEmpty() && !entry.photos.isEmpty())options.add(entry);
            }catch(CameraAccessException|RuntimeException ex){error=ex;}
        }
        if(options.isEmpty() && error!=null)throw new IllegalStateException("系统人像扩展查询失败："+CameraEngine.reason(error),error);
        return options;
    }
    static PortraitMode find(List<Options> options,CameraCatalog.Lens current,float target,Size wanted){
        PortraitMode best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(Options item:options){
            CameraCatalog.Lens lens=item.lens;
            float z=item.zoom==null?1:item.zoom.clamp(target/lens.base);
            double distance=Math.abs(Math.log(lens.base*z/target));
            double score=distance+(item.keys.contains(CaptureRequest.CONTROL_AF_REGIONS)?0:.0005)
                    +(lens.id.equals(current.id)?0:lens.id.equals(current.deviceId())?.0001:.0002);
            if(score>=bestScore)continue;
            Size jpg=item.photos.contains(wanted)?wanted:CameraCatalog.pick(item.photos.toArray(new Size[0]),
                    CameraCatalog.area(wanted),CameraCatalog.aspect(wanted));
            Size view=CameraCatalog.pick(item.previews.toArray(new Size[0]),1280*720,CameraCatalog.aspect(jpg));
            Size shared=lens.liveSize();
            if(item.previews.contains(shared) && Math.abs(CameraCatalog.aspect(view)-CameraCatalog.aspect(shared))<.01f)
                view=shared;
            best=new PortraitMode(lens,view,jpg,item.keys,z);bestScore=score;
            best.reportsFocus=item.reportsFocus;best.reportsFaces=item.reportsFaces;
            if(item.modes!=null)best.afModes=item.modes;
        }
        return best;
    }
    interface Listener {void ready();void failed(String reason);default void faces(RectF[] boxes){}}
    boolean ready(){return session!=null;}
    void open(CameraDevice device,Surface preview,Surface output,Executor worker,Executor executor,Listener listener){
        final int token=++generation;this.executor=executor;previewTarget=preview;triggerRejected=false;faceRequestRejected=false;previewListener=listener;
        ExtensionSessionConfiguration config=new ExtensionSessionConfiguration(TYPE,Arrays.asList(new OutputConfiguration(preview),
                new OutputConfiguration(output)),executor,new CameraExtensionSession.StateCallback(){
            @Override public void onConfigured(CameraExtensionSession s){
                if(token!=generation){quietClose(s);return;}
                session=s;
                try{repeat();listener.ready();}catch(Exception e){listener.failed(CameraEngine.reason(e));}
            }
            @Override public void onConfigureFailed(CameraExtensionSession s){
                if(token==generation)listener.failed("系统拒绝人像取景与 JPEG 输出组合");
            }
            @Override public void onClosed(CameraExtensionSession s){
                if(token==generation && session==s){session=null;listener.failed("系统已关闭人像会话");}
            }
        });
        // Vendor initialization can block. Only the framework call leaves the main
        // looper. Session, focus and UI state are still owned by the callback executor.
        worker.execute(()->{
            if(token!=generation)return;
            try{device.createExtensionSession(config);}
            catch(CameraAccessException|RuntimeException failure){
                executor.execute(()->{if(token==generation)listener.failed(CameraEngine.reason(failure));});
            }
        });
    }
    private CaptureRequest.Builder request(int template,Surface target)throws CameraAccessException{
        CaptureRequest.Builder b=session.getDevice().createCaptureRequest(template);b.addTarget(target);
        applyControls(b);
        if(template==CameraDevice.TEMPLATE_PREVIEW && reportsFaces && !faceRequestRejected && lens.faceDetect!=0 && keys.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE))
            b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE,faceWanted && focus==null?lens.faceDetect:CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF);
        return b;
    }
    private void applyControls(CaptureRequest.Builder b){
        if(adjustable)b.set(CaptureRequest.EXTENSION_STRENGTH,strength);
        if(keys.contains(CaptureRequest.CONTROL_ZOOM_RATIO))b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoomRatio);
        if(keys.contains(CaptureRequest.CONTROL_AF_MODE)){
            int selected=-1;
            if(focus!=null && focus.useTrigger && !focus.continuous && hasMode(CaptureRequest.CONTROL_AF_MODE_AUTO))selected=CaptureRequest.CONTROL_AF_MODE_AUTO;
            else if(hasMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE))selected=CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
            else if(hasMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO))selected=CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
            else if(hasMode(CaptureRequest.CONTROL_AF_MODE_AUTO))selected=CaptureRequest.CONTROL_AF_MODE_AUTO;
            if(selected>=0)b.set(CaptureRequest.CONTROL_AF_MODE,selected);
        }
        if(focusRegion){
            MeteringRectangle r=focus!=null?focus.region:new MeteringRectangle(activeArray,MeteringRectangle.METERING_WEIGHT_DONT_CARE);
            b.set(CaptureRequest.CONTROL_AF_REGIONS,new MeteringRectangle[]{r});
        }
    }
    private boolean hasMode(int value){
        if(afModes!=null)for(int mode:afModes)if(mode==value)return true;
        return false;
    }
    void repeat()throws CameraAccessException{
        if(session==null)return;
        CameraExtensionSession.ExtensionCaptureCallback callback=focus!=null && focus.listening && reportsFocus?focus:frames;
        try{session.setRepeatingRequest(request(CameraDevice.TEMPLATE_PREVIEW,previewTarget).build(),executor,callback);}
        catch(IllegalArgumentException|UnsupportedOperationException e){
            if(!reportsFaces || faceRequestRejected || !keys.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE))throw e;
            faceRequestRejected=true;
            session.setRepeatingRequest(request(CameraDevice.TEMPLATE_PREVIEW,previewTarget).build(),executor,callback);
        }
    }
    String focusInfo(){
        return (focusRegion?(triggerRejected?"点选区域 · 触发被拒":focusTrigger?"点选区域 + 主动对焦":"点选对焦区域"):focusTrigger?"主动对焦 · 系统选点":"系统选点")
                +(reportsFocus?" · 提供合焦回报":" · 无合焦回报");
    }
    interface FocusListener {void result(CameraEngine.Focus state);}
    private final class FocusAttempt extends CameraExtensionSession.ExtensionCaptureCallback {
        final MeteringRectangle region;
        final boolean useTrigger,continuous;
        final FocusListener listener;
        boolean listening=true,sawScan,passiveScan;
        int focusedFrames;
        long triggerStart=Long.MAX_VALUE;
        CaptureRequest startRequest;
        FocusAttempt(MeteringRectangle region,FocusListener listener,boolean trigger,boolean continuous){
            this.region=region;this.listener=listener;useTrigger=trigger;this.continuous=continuous;
        }
        @Override public void onCaptureStarted(CameraExtensionSession s,CaptureRequest r,long timestamp){
            if(focus==this && s==session && r==startRequest)triggerStart=timestamp;
        }
        @Override public void onCaptureResultAvailable(CameraExtensionSession s,CaptureRequest r,TotalCaptureResult result){
            if(focus!=this || s!=session || !listening)return;
            if(continuous && !useTrigger && Objects.equals(result.get(CaptureResult.LENS_STATE),CaptureResult.LENS_STATE_MOVING)){
                passiveScan=true;focusedFrames=0;return;
            }
            observe(r==startRequest,result.get(CaptureResult.SENSOR_TIMESTAMP),result.get(CaptureResult.CONTROL_AF_STATE));
        }
        private void observe(boolean fromTrigger,Long timestamp,Integer state){
            if(state==null)return;
            if(continuous && !useTrigger){
                if(state==CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED){
                    if(passiveScan || ++focusedFrames>=2)listener.result(CameraEngine.Focus.LOCKED);
                }else{
                    focusedFrames=0;passiveScan=state==CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN;
                }
                return;
            }
            if(useTrigger && !fromTrigger && triggerStart!=Long.MAX_VALUE && timestamp!=null && timestamp<triggerStart)return;
            if(state==CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN)sawScan=true;
            // A new repeating request can report the previous lock before START reaches the lens.
            if(useTrigger && !fromTrigger && !sawScan && (timestamp==null || timestamp<triggerStart))return;
            if(state==CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || (!useTrigger && state==CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED))
                listener.result(CameraEngine.Focus.LOCKED);
            else if(state==CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED || (!useTrigger && state==CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED))
                listener.result(CameraEngine.Focus.MISSED);
        }
        private void rejected(){
            if(!listening)return;
            try{listener.result(retryRegion(this));}
            catch(CameraAccessException|RuntimeException e){listener.result(CameraEngine.Focus.REJECTED);}
        }
        @Override public void onCaptureFailed(CameraExtensionSession s,CaptureRequest r){
            if(focus==this && s==session && r==startRequest)rejected();
        }
        @Override public void onCaptureSequenceAborted(CameraExtensionSession s,int sequence){
            // Replacing a repeating request is normal. Only the single START sequence matters.
            if(focus==this && s==session && sequence==triggerSequence)rejected();
        }
        int triggerSequence=-1;
    }
    private MeteringRectangle meteringRegion(float x,float y){
        if(!focusRegion)return null;
        int size=Math.max(1,Math.min(activeArray.width(),activeArray.height())/9);
        int left=Math.max(activeArray.left,Math.min(activeArray.right-size,activeArray.left+Math.round(x*activeArray.width())-size/2));
        int top=Math.max(activeArray.top,Math.min(activeArray.bottom-size,activeArray.top+Math.round(y*activeArray.height())-size/2));
        return new MeteringRectangle(left,top,size,size,MeteringRectangle.METERING_WEIGHT_MAX);
    }
    private CameraEngine.Focus retryRegion(FocusAttempt attempt)throws CameraAccessException{
        if(attempt.region==null)return CameraEngine.Focus.REJECTED;
        triggerRejected=true;
        focus=new FocusAttempt(attempt.region,attempt.listener,false,false);
        repeat();
        return reportsFocus?CameraEngine.Focus.SCANNING:CameraEngine.Focus.TARGETED;
    }
    CameraEngine.Focus focus(float x,float y,boolean halfPress,FocusListener listener)throws CameraAccessException{
        if(!focusRegion && !focusTrigger)return CameraEngine.Focus.SYSTEM;
        // In AUTO a new START retriggers a finished scan. A pending scan or a
        // continuous-mode lock still needs CANCEL before aiming at the next subject.
        boolean settledAuto=focus!=null && !focus.continuous && !focus.listening && focus.startRequest!=null
                && keys.contains(CaptureRequest.CONTROL_AF_MODE) && hasMode(CaptureRequest.CONTROL_AF_MODE_AUTO);
        if(!settledAuto)cancelFocus();
        boolean trigger=focusTrigger && !triggerRejected;
        boolean continuous=!halfPress && focusRegion && trigger && reportsFocus && keys.contains(CaptureRequest.CONTROL_AF_MODE)
                && hasMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        focus=new FocusAttempt(meteringRegion(x,y),listener,trigger && !continuous,continuous);
        try{return submitFocus();}
        catch(IllegalArgumentException|UnsupportedOperationException e){
            if(!continuous)throw e;
            return triggerPoint(false);
        }
    }
    boolean canTrack(){
        return focusRegion && (hasMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) || hasMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO))
                && keys.contains(CaptureRequest.CONTROL_AF_MODE);
    }
    void track(float x,float y,FocusListener listener)throws CameraAccessException{
        focus=new FocusAttempt(meteringRegion(x,y),listener,false,true);
        focus.listening=false;repeat();
    }
    boolean followingPoint(){return focus!=null && focus.continuous && !focus.useTrigger;}
    boolean canTriggerPoint(){return focus!=null && focusTrigger && !triggerRejected;}
    boolean movingToPoint(){return followingPoint() && focus.passiveScan;}
    CameraEngine.Focus triggerPoint(boolean lockContinuous)throws CameraAccessException{
        FocusAttempt previous=focus;
        if(previous.startRequest!=null)cancelFocus();
        focus=new FocusAttempt(previous.region,previous.listener,true,lockContinuous);
        return submitFocus();
    }
    private CameraEngine.Focus submitFocus()throws CameraAccessException{
        try{repeat();}catch(IllegalArgumentException|UnsupportedOperationException e){
            if(!focus.useTrigger || !focusRegion)throw e;
            return retryRegion(focus);
        }
        if(focus.useTrigger){
            focus.startRequest=triggerRequest(CaptureRequest.CONTROL_AF_TRIGGER_START);
            try{focus.triggerSequence=session.capture(focus.startRequest,executor,focus);}
            catch(CameraAccessException|RuntimeException e){
                if(!focusRegion)throw e;
                return retryRegion(focus);
            }
        }
        if(reportsFocus)return CameraEngine.Focus.SCANNING;
        return focusRegion?CameraEngine.Focus.TARGETED:CameraEngine.Focus.REQUESTED;
    }
    private CaptureRequest triggerRequest(int trigger)throws CameraAccessException{
        CaptureRequest.Builder b=request(CameraDevice.TEMPLATE_PREVIEW,previewTarget);
        b.set(CaptureRequest.CONTROL_AF_TRIGGER,trigger);return b.build();
    }
    void stopFocusResults(){if(focus!=null)focus.listening=false;}
    void cancelFocus(){
        try{
            if(focus!=null && focus.startRequest!=null && session!=null)
                session.capture(triggerRequest(CaptureRequest.CONTROL_AF_TRIGGER_CANCEL),executor,frames);
        }catch(CameraAccessException|RuntimeException e){android.util.Log.w("ChromaAF","Portrait AF cancel",e);}
        finally{focus=null;}
    }
    void capture(Surface output,int degrees,Runnable failed)throws CameraAccessException{
        CaptureRequest.Builder b=request(CameraDevice.TEMPLATE_STILL_CAPTURE,output);
        b.set(CaptureRequest.JPEG_ORIENTATION,degrees);b.set(CaptureRequest.JPEG_QUALITY,(byte)95);
        session.capture(b.build(),executor,new CameraExtensionSession.ExtensionCaptureCallback(){
            @Override public void onCaptureFailed(CameraExtensionSession s,CaptureRequest r){failed.run();}
            @Override public void onCaptureSequenceAborted(CameraExtensionSession s,int sequence){failed.run();}
        });
    }
    void stopRepeating()throws CameraAccessException{if(session!=null)session.stopRepeating();}
    private static void quietClose(CameraExtensionSession s){try{s.close();}catch(CameraAccessException|RuntimeException ignored){}}
    void close(){generation++;focus=null;previewListener=null;if(session!=null)quietClose(session);session=null;previewTarget=null;}
}
