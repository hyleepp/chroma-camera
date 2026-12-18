package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.Face;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.*;
import android.os.*;
import android.util.*;
import android.view.Surface;
import android.view.SurfaceHolder;
import java.util.*;
import java.util.concurrent.Executor;

final class CameraEngine {
    private static final int POINT_RESPONSE_MS=450, AF_TIMEOUT_MS=2400, TOUCH_TARGET_MS=5000;
    interface Ui extends SaveQueue.Observer {
        void focusStatus(Focus state);
        void controlsChanged();
        void faces(RectF[] boxes);
        void trackingEnded();
        void meterChanged();
        void notice(String text);
        void cameraError(String reason);
        void rawRejected();
        boolean sizeRejected(boolean shotLost);
        boolean routeRejected();
        void liveRejected(String reason);
        void retryLiveSize();
        void portraitError(String reason);
    }
    enum Focus {
        IDLE(""), SCANNING("正在对焦"), LOCKED("已合焦"), MISSED("未合焦"),
        UNKNOWN("合焦未确认"), UNSUPPORTED("此镜头未提供主动对焦"),
        TARGETED("已指定对焦区域"), REQUESTED("已请求对焦"), SYSTEM("系统人像自动选点"), REJECTED("人像对焦请求失败");
        final String label;
        Focus(String label){this.label=label;}
    }
    private final Ui ui;
    private final Executor portraitWorker;
    final CameraManager manager;
    final SurfaceHolder holder;
    final Handler main=new Handler(Looper.getMainLooper());
    final SaveQueue saves;
    private SaveQueue.Slot slot;
    CameraCatalog.Lens lens;
    PortraitMode portrait;
    Size previewSize(){return portrait!=null?portrait.preview:lens.preview;}
    void switchPortrait(PortraitMode mode,CameraCatalog.Lens camera,float global,Size jpgSize,boolean dng,Size dngSize){
        // The activity supplies the matching texture or native surface before re-enabling.
        enabled=false;
        boolean switchingFromReadySession=session!=null || portrait!=null && portrait.ready();
        closeSession(switchingFromReadySession && device!=null && device.getId().equals(camera.deviceId()));
        fastRejected=false;variableFallback=null;portrait=mode;lens=camera;zoom=global;
        jpegSize=jpgSize;rawWanted=dng;rawSize=dngSize;
        failed=false;Size p=previewSize();holder.setFixedSize(p.getWidth(),p.getHeight());
    }
    void portraitStrength(int value){
        if(portrait==null||!portrait.adjustable||portrait.strength==value)return;
        portrait.strength=value;
        if(ready())repeat();
    }
    Size jpegSize,rawSize;
    LensReport reading;
    int readingsAtZoom;
    private CameraDevice device;
    private boolean awaitingSession,reusingDevice;
    private Surface liveInput;
    private CameraCaptureSession session;
    private CaptureStream jpg,raw;
    private boolean draining,enabled,opening,failed,surfaceLive,halfHeld,touchTarget;
    private Focus focusState=Focus.IDLE;
    private Object focusTag;
    private boolean followingPoint,activeTrigger,passiveScan;
    private long firstFocusedFrame=-1,focusStarted;
    private final Runnable fallbackFocus=this::fallbackFocus;
    String focusTiming="";
    private float manualDistance=Float.NaN, pendingFocusSteps, desiredEv;
    private Object manualProbe;
    final ProExposure pro=new ProExposure();
    boolean faceWanted=true;
    private boolean faceHalf,subjectTracking,automaticSubject;
    private RectF autoFace;
    private MeteringRectangle[] autoFaceRegion;
    private float trackedX,trackedY;
    private final Set<CameraCatalog.Lens> rejectedDetection=new HashSet<>();
    private PreviewStats stats;
    private final Set<CameraCatalog.Lens> rejectedFace=new HashSet<>();
    private String faceReport;
    private boolean meterOn;
    private HandlerThread meterThread;
    private Handler meterHandler;
    private float meterX=.5f,meterY=.5f;
    private int scanMode=CaptureRequest.CONTROL_AF_MODE_OFF;
    private CaptureRequest.Builder repeatingBuilder;
    private CaptureRequest repeatingRequest;
    private final Set<CameraCatalog.Lens> rejectedZsl=new HashSet<>();
    private long previewChangedAt;
    boolean rawWanted,warm;
    float zoom=1;
    private int epoch;
    private Range<Integer> fps;
    private int policyGoal=60,streamLimit;
    private boolean fastRejected;
    private Range<Integer> variableFallback;
    private long sensorPeriod,sensorSampleAt;
    private MeteringRectangle[] focusRegion;
    private static final class Ticket {
        final PhotoStore.Shot shot;
        CaptureStream.Frame jpeg,raw; TotalCaptureResult result;
        long submitted,startCallback,jpegArrived;
        boolean zsl;
        String timing(CameraCharacteristics camera,CaptureResult frame){
            String text="按下 → 提交请求 "+ms(submitted-shot.pressedNanos)+" ms";
            Long stamp=frame==null?null:frame.get(CaptureResult.SENSOR_TIMESTAMP);
            if(stamp!=null && stamp>0 && stamp<=jpegArrived && Objects.equals(camera.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE),
                    CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME)){
                long delta=ms(stamp-shot.pressedNanos);
                text+="\n成片帧相对按下 "+(delta>0?"+":"")+delta+" ms";
            }else if(startCallback>0){
                text+="\n按下 → 收到曝光开始回调 "+ms(startCallback-shot.pressedNanos)+" ms";
            }
            return text+"\n按下 → 收到 JPEG "+ms(jpegArrived-shot.pressedNanos)+" ms"+(zsl?" · 已请求系统 ZSL":"");
        }
        private static long ms(long nanos){return Math.round(nanos/1_000_000.0);}
        Ticket(PhotoStore.Shot s){shot=s;}
    }
    private Ticket ticket;
    private final Runnable timeout=()->abortShot("拍摄超时，可再试一次");
    private final Runnable unlockFocus=this::endFocus;
    private final Runnable focusTimeout=()->finishScan(Focus.UNKNOWN);
    CameraEngine(Context ctx,SurfaceHolder holder,SaveQueue saves,Ui ui,Executor portraitWorker){
        this.portraitWorker=portraitWorker;
        this.holder=holder;this.saves=saves;this.ui=ui;
        manager=ctx.getSystemService(CameraManager.class);
    }
    boolean ready(){return (session!=null || portrait!=null && portrait.ready())&&!failed&&enabled&&!draining;}
    boolean busy(){return ticket!=null;}
    private long rawBytes(boolean withRaw){
        return withRaw&&rawSize!=null?2L*CameraCatalog.area(rawSize):0;
    }
    private boolean largeJpeg(){return jpegSize!=null && CameraCatalog.area(jpegSize)>24_000_000;}
    boolean room(boolean withRaw){return (jpg==null || jpg.hasRoom()) && saves.hasRoom(rawBytes(withRaw));}
    private boolean maximumPixels(){return lens.pixels.maximum(jpegSize,rawSize);}
    boolean canFocus(){return ready()&&ticket==null;}
    boolean blocked(){return failed;}
    int previewGoal(){return policyGoal;}
    int frameLimit(){
        int goal=fastRejected?Math.min(30,policyGoal):policyGoal;
        if(portrait!=null)return policyGoal;
        return fps==null?goal:Math.min(goal,fps.getUpper());
    }
    float sensorFps(){
        return sensorPeriod>0 && SystemClock.elapsedRealtime()-sensorSampleAt<4500?1_000_000_000f/sensorPeriod:0;
    }
    Range<Integer> requestedFps(){return fps;}
    int streamFpsLimit(){return streamLimit;}
    private void chooseFps(){
        fps=lens==null || portrait!=null?null:CameraCatalog.fps(lens.sessionFps,fastRejected?Math.min(30,policyGoal):policyGoal,streamLimit);
        if(!fastRejected && variableFallback!=null && fps!=null && variableFallback.getUpper().equals(fps.getUpper()))fps=variableFallback;
    }
    int fpsMax(){return fps==null?0:fps.getUpper();}
    void select(CameraCatalog.Lens next,float global,boolean withRaw,Size size,Size dng){
        boolean rebuild=next!=lens||withRaw!=rawWanted||!Objects.equals(jpegSize,size)||!Objects.equals(rawSize,dng);
        if(zoom!=global){
            if(autoFace!=null){clearAutoFace();repeatingBuilder=null;}
            if(focusTag!=null && !rebuild){cancelTrigger();clearFocus();}
            touchTarget=false;reading=null;readingsAtZoom=0;
            if(!rebuild && lens!=null && lens.halIntermediate(global)!=lens.halIntermediate(zoom))repeatingBuilder=null;
        }
        zoom=global;
        if(rebuild){
            fastRejected=false;variableFallback=null;
            closeSession(device!=null && next==lens && !busy());
            if(lens!=next && next!=null){manualDistance=Float.NaN;pro.lens(next);meterX=meterY=.5f;}
            lens=next;rawWanted=withRaw;jpegSize=size;rawSize=dng;failed=false;
            if(lens!=null)holder.setFixedSize(lens.preview.getWidth(),lens.preview.getHeight());
        }
        if(rebuild||device==null)openIfReady();else repeat();
    }
    // Stop using a retiring Surface before releasing it. A pending still owns its
    // outputs until delivery, even when the activity is going to the background.
    void waitForPreview(){
        if(!enabled)return;
        if(busy()){enabled(false);return;}
        enabled=false;
        closeSession(device!=null && (portrait==null || portrait.ready()));
    }
    void enabled(boolean on){
        boolean changed=enabled!=on;enabled=on;
        if(on)openIfReady();
        else if(changed || awaitingSession){suspendCamera();failed=false;}
    }
    private void suspendCamera(){
        if(subjectTracking)stopSubject();
        if(ticket==null){closeCamera();return;}
        if(draining)return;
        draining=true;
        // The submitted still request only targets the image readers. Let it finish when the preview leaves.
        try{if(portrait!=null)portrait.stopRepeating();else if(session!=null)session.stopRepeating();}catch(Exception ignored){}
    }
    void surface(boolean on){
        surfaceLive=on;
        if(on)openIfReady();else suspendCamera();
    }
    void liveInput(Surface input){
        if(liveInput==input)return;
        liveInput=input;fastRejected=false;variableFallback=null;
        if(draining || awaitingSession)return;
        closeCamera();failed=false;openIfReady();
    }
    private Surface previewTarget(){return liveInput==null?holder.getSurface():liveInput;}
    void retry(){failed=false;closeCamera();openIfReady();}
    void previewPolicy(int goal){
        if(goal==policyGoal)return;
        policyGoal=goal;warm=goal<=15;chooseFps();sensorPeriod=0;
        repeatingBuilder=null;repeat();ui.changed();
    }
    private void openIfReady(){
        if(!enabled||!surfaceLive||failed||opening||(device!=null && !awaitingSession)||lens==null||!holder.getSurface().isValid())return;
        if(portrait!=null && liveInput==null){
            Rect frame=holder.getSurfaceFrame();Size p=portrait.preview;
            if(frame.width()!=p.getWidth() || frame.height()!=p.getHeight())return;
        }
        if(awaitingSession){
            awaitingSession=false;reusingDevice=true;
            configure(epoch);return;
        }
        final int generation=epoch; opening=true;
        try {manager.openCamera(lens.deviceId(),new CameraDevice.StateCallback(){
            @Override public void onOpened(CameraDevice d){
                if(generation!=epoch){d.close();return;}opening=false;device=d;configure(generation);
            }
            @Override public void onDisconnected(CameraDevice d){
                if(generation==epoch || d==device){device=null;fail("相机连接已断开");}
                d.close();
            }
            @Override public void onError(CameraDevice d,int err){
                if(generation==epoch || d==device){
                    if(reusingDevice){retry();return;}
                    device=null;
                    if(err==CameraDevice.StateCallback.ERROR_CAMERA_DEVICE && !busy() && backOffFastRange()){
                        closeCamera();openIfReady();
                    }else if(err!=CameraDevice.StateCallback.ERROR_CAMERA_DEVICE || !ui.routeRejected())fail("打开相机失败（"+err+"）");
                }
                d.close();
            }
        },main);}catch(Exception e){if(!ui.routeRejected())fail("无法打开相机："+reason(e));}
    }
    private void configure(final int gen){
        try {
            jpg=new CaptureStream(jpegSize.getWidth(),jpegSize.getHeight(),ImageFormat.JPEG,largeJpeg()?1:SaveQueue.SLOTS);
            CaptureStream j=jpg;j.reader.setOnImageAvailableListener(r->imageAvailable(j,false,gen),main);
            if(portrait!=null){
                portrait.faceWanted=faceWanted;
                portrait.open(device,previewTarget(),jpg.reader.getSurface(),portraitWorker,main::post,new PortraitMode.Listener(){
                    public void ready(){if(epoch==gen){reusingDevice=false;ui.changed();}}
                    public void faces(RectF[] boxes){if(epoch==gen && enabled)ui.faces(boxes);}
                    public void failed(String why){if(epoch==gen)configError(why);}
                });
                return;
            }
            streamLimit=CameraCatalog.streamCeiling(lens,liveInput==null?lens.preview:lens.liveSize(),jpegSize,rawWanted?rawSize:null);
            chooseFps();
            List<Surface> surfaces=new ArrayList<>();surfaces.add(previewTarget());surfaces.add(jpg.reader.getSurface());
            if(rawWanted&&rawSize!=null){
                raw=new CaptureStream(rawSize.getWidth(),rawSize.getHeight(),ImageFormat.RAW_SENSOR,saves.rawCapacity(rawBytes(true)));
                CaptureStream stream=raw;stream.reader.setOnImageAvailableListener(r->imageAvailable(stream,true,gen),main);surfaces.add(raw.reader.getSurface());
            }
            CameraCaptureSession.StateCallback callback=new CameraCaptureSession.StateCallback(){
                @Override public void onConfigured(CameraCaptureSession s){
                    if(epoch!=gen){s.close();return;}
                    reusingDevice=false;session=s;repeat();ui.changed();
                }
                @Override public void onConfigureFailed(CameraCaptureSession s){
                    s.close();if(epoch==gen)configError("当前输出组合配置失败");
                }
            };
            CameraCharacteristics owner=lens.parent==null?lens.c:lens.parent.c;
            List<CaptureRequest.Key<?>> sessionKeys=owner.getAvailableSessionKeys();
            boolean initializeFast=fps!=null && fps.getUpper()>30 && sessionKeys!=null && sessionKeys.contains(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
            if(!initializeFast && lens.parent==null && !maximumPixels())device.createCaptureSession(surfaces,callback,main);
            else{
                List<OutputConfiguration> outputs=new ArrayList<>();
                for(Surface surface:surfaces){
                    OutputConfiguration output=new OutputConfiguration(surface);
                    if(lens.parent!=null)output.setPhysicalCameraId(lens.id);
                    if(maximumPixels() && Build.VERSION.SDK_INT>=31)output.addSensorPixelModeUsed(surface==surfaces.get(0)?
                            CameraMetadata.SENSOR_PIXEL_MODE_DEFAULT:CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION);
                    outputs.add(output);
                }
                SessionConfiguration config=new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,outputs,main::post,callback);
                if(initializeFast){
                    CaptureRequest.Builder initial=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    initial.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,fps);config.setSessionParameters(initial.build());
                }
                device.createCaptureSession(config);
            }
        } catch(Exception e){configError(reason(e));}
    }
    private boolean backOffFastRange(){
        if(fastRejected || fps==null || fps.getUpper()<=30 || policyGoal<=30)return false;
        if(fps.getLower().equals(fps.getUpper()) && variableFallback==null)
            variableFallback=CameraCatalog.variableAt(lens.sessionFps,fps.getUpper());
        else fastRejected=true;
        if(variableFallback==null)fastRejected=true;
        chooseFps();repeatingBuilder=null;sensorPeriod=0;
        return true;
    }
    private void configError(String error){
        if(reusingDevice){retry();return;}
        if(portrait!=null){ui.portraitError(error);return;}
        if(backOffFastRange()){closeCamera();openIfReady();return;}
        if(liveInput!=null && !lens.liveSize().equals(lens.preview)){
            lens.preferNativePreviewSize=true;ui.retryLiveSize();return;
        }
        if(ui.sizeRejected(false))return;
        if(lens!=null && (rawWanted || !lens.logical) && ui.routeRejected())return;
        if(liveInput!=null){ui.liveRejected(error);return;}
        if(rawWanted){closeCamera();ui.rawRejected();}
        else fail("无法启动取景："+error);
    }
    private void fail(String text){
        if(portrait!=null){ui.portraitError(text);return;}
        failed=true;closeCamera();ui.cameraError(text);ui.changed();
    }
    private void closeCamera(){closeSession(false);}
    private void closeSession(boolean keepDevice){
        awaitingSession=keepDevice;reusingDevice=false;
        epoch++;opening=false;draining=false;fps=null;streamLimit=0;sensorPeriod=0;main.removeCallbacks(timeout);
        meterOn=false;repeatingRequest=null;stats=null;clearAutoFace();
        if(meterThread!=null){meterThread.quitSafely();meterThread=null;meterHandler=null;}
        faceReport=null;pro.clearReading();reading=null;readingsAtZoom=0;
        clearFocus();
        if(ticket!=null){if(ticket.raw!=null)ticket.raw.close();if(ticket.jpeg!=null)ticket.jpeg.close();ticket=null;}
        saves.release(slot);slot=null;cancelManualProbe();
        if(portrait!=null)portrait.close();
        if(session!=null){session.close();session=null;}
        if(!keepDevice && device!=null){device.close();device=null;}
        if(jpg!=null){jpg.retire();jpg=null;}
        if(raw!=null){raw.retire();raw=null;}
    }
    private static boolean contains(int[] arr,int v){if(arr!=null)for(int x:arr)if(x==v)return true;return false;}
    private int afMode(){
        int[] modes=lens.c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if(contains(modes,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE))return CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
        if(contains(modes,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO))return CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
        if(contains(modes,CaptureRequest.CONTROL_AF_MODE_AUTO))return CaptureRequest.CONTROL_AF_MODE_AUTO;
        return CaptureRequest.CONTROL_AF_MODE_OFF;
    }
    private boolean useFacePriority(){
        return faceWanted && lens!=null && lens.facePriority && !rejectedFace.contains(lens)
                && Float.isNaN(manualDistance) && pro.metering==0 && (focusTag==null || faceHalf);
    }
    boolean automaticHalfTarget(){return faceHalf;}
    void setFacePriority(boolean on){
        faceWanted=on;faceReport=null;if(portrait!=null)portrait.faceWanted=on;
        if(on && lens!=null){rejectedFace.remove(lens);rejectedDetection.remove(lens);}
        if(!on)clearAutoFace();
        if((faceHalf || (subjectTracking && !automaticSubject)) && !on)endFocus();
        else{repeatingBuilder=null;repeat();}
        ui.controlsChanged();
    }
    String faceStatus(){
        if(!faceWanted)return "已关闭";
        if(lens==null || !lens.facePriority)return displayFaces()?"人脸检测 · 连续区域对焦":"当前镜头未开放人脸优先";
        if(rejectedFace.contains(lens))return "相机拒绝请求，已回退";
        if(!Float.isNaN(manualDistance))return "手动对焦中";
        if(pro.metering!=0)return "使用指定测光区域";
        if(focusTag!=null && !faceHalf)return "使用指定对焦区域";
        return faceReport==null?"当前镜头支持，等待相机回报":faceReport;
    }
    private void readFaceMode(CaptureResult result){
        if(result==null){faceReport="已请求，缺少当前镜头回报";return;}
        Integer mode=result.get(CaptureResult.CONTROL_MODE), scene=result.get(CaptureResult.CONTROL_SCENE_MODE);
        if(mode==null || scene==null)faceReport="已请求，相机未回报模式";
        else if(mode==CaptureRequest.CONTROL_MODE_USE_SCENE_MODE && scene==CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY)
            faceReport="相机已确认人脸优先模式";
        else faceReport="已请求，相机回报其他模式";
    }
    float focusLimit(){return lens==null?0:lens.focusLimit;}
    int focusPercent(){return Float.isNaN(manualDistance)||focusLimit()<=0?-1:Math.round(100*manualDistance/focusLimit());}
    void focusPercent(int percent){
        if(!canFocus()||focusLimit()<=0)return;
        cancelManualProbe();
        if(percent<0){leaveManualFocus();ui.controlsChanged();}
        else setDistance(focusLimit()*Math.min(100,percent)/100f,0);
    }
    void exposureValue(int index){
        if(!canFocus() || !exposureSupported() || pro.fixed())return;
        desiredEv=lens.evRange.clamp(index)*lens.evStep;updateExposure();
    }
    void proChanged(){if(pro.metering!=0)clearAutoFace();repeatingBuilder=null;repeat();ui.controlsChanged();}
    void proNotice(String message){ui.notice(message);}
    void meterVisible(boolean enabled){
        if(meterOn==enabled)return;
        meterOn=enabled;
        if(focusState!=Focus.SCANNING)refreshPreviewCallback();
    }
    private void refreshPreviewCallback(){
        if(!ready() || session==null || repeatingRequest==null)return;
        try{submitPreview();}catch(CameraAccessException|RuntimeException e){repeat();}
    }
    // Sample metadata from frames already queued for the viewfinder. Posting one sample here
    // avoids adding metering captures ahead of focus or shutter requests.
    private void submitPreview()throws CameraAccessException{
        if(focusState==Focus.SCANNING){
            session.setRepeatingRequest(repeatingRequest,focusResults,main);return;
        }
        if(meterThread==null){
            meterThread=new HandlerThread("Camera metadata",android.os.Process.THREAD_PRIORITY_BACKGROUND);
            meterThread.start();meterHandler=new Handler(meterThread.getLooper());stats=new PreviewStats();
        }
        session.setRepeatingRequest(repeatingRequest,stats,meterHandler);
    }
    private final class PreviewStats extends CameraCaptureSession.CaptureCallback {
        private long firstStamp,lastStamp,nextMeter,nextFaces;
        private int intervals;
        private boolean hadFaces;
        @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest r,TotalCaptureResult result){
            long now=SystemClock.uptimeMillis();
            Long stamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
            if(stamp!=null && stamp>0 && stamp!=lastStamp){
                if(firstStamp==0 || stamp<lastStamp || stamp-lastStamp>500_000_000L){firstStamp=stamp;intervals=0;}
                else intervals++;
                lastStamp=stamp;
                if(intervals>0 && stamp-firstStamp>=700_000_000L){
                    long period=(stamp-firstStamp)/intervals;firstStamp=stamp;intervals=0;
                    main.post(()->{if(s==session){sensorPeriod=period;sensorSampleAt=SystemClock.elapsedRealtime();}});
                }
            }
            if(now>=nextMeter){
                nextMeter=now+850;
                main.post(()->{if(s==session && r==repeatingRequest && meterOn && enabled && !draining)readMeter(result);});
            }
            if(now<nextFaces)return;
            nextFaces=now+90;
            Integer detection=r.get(CaptureRequest.STATISTICS_FACE_DETECT_MODE);
            if(detection==null || detection==CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF)return;
            // Physical results use the selected module's coordinate system. Logical results use the owner's.
            main.post(()->{
                if(s!=session || r!=repeatingRequest || !displayFaces())return;
                CaptureResult source=sensorResult(result);
                if(source==null || source.get(CaptureResult.STATISTICS_FACES)==null){
                    if(lens.parent!=null && !lens.id.equals(result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))){
                        if(hadFaces){applyFaces(null);hadFaces=false;}return;
                    }
                    source=result;
                }
                Face[] faces=source.get(CaptureResult.STATISTICS_FACES);
                boolean present=faces!=null && faces.length>0;
                if(present || hadFaces){
                    Rect bounds=source.get(CaptureResult.SCALER_CROP_REGION);
                    if(bounds==null || bounds.isEmpty())bounds=(source==result && lens.parent!=null?lens.parent.c:lens.c)
                            .get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                    applyFaces(faceBoxes(faces,bounds));hadFaces=present;
                }
            });
        }
        @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest r,CaptureFailure failure){
            if(failure.getReason()!=CaptureFailure.REASON_ERROR)return;
            main.post(()->{
                if(s!=session || r!=repeatingRequest || !ready())return;
                if(displayFaces()){rejectDetection();repeat();}
                else if(backOffFastRange()){repeat();ui.changed();}
                else if(useFacePriority()){rejectedFace.add(lens);repeatingBuilder=null;repeat();ui.controlsChanged();}
                else if(subjectTracking){stopSubject();ui.notice("此镜头拒绝连续区域追焦");}
            });
        }
    }
    private boolean displayFaces(){
        return faceWanted && lens!=null && lens.faceDetect!=0 && !rejectedDetection.contains(lens)
                && Float.isNaN(manualDistance) && pro.metering==0 && (focusTag==null || faceHalf)
                && (useFacePriority() || supportsSubject());
    }
    private void applyFaces(RectF[] boxes){
        // A face-detect HAL may return boxes without offering the FACE_PRIORITY scene mode.
        if(!useFacePriority() && focusTag==null){
            RectF next=null;float best=0;
            if(boxes!=null)for(RectF box:boxes){
                float score=box.width()*box.height();
                if(autoFace!=null && box.contains(autoFace.centerX(),autoFace.centerY()))score+=1;
                if(score>best){next=box;best=score;}
            }
            if(next==null && autoFace!=null || next!=null && (autoFace==null ||
                    Math.hypot(next.centerX()-autoFace.centerX(),next.centerY()-autoFace.centerY())>.024)){
                autoFace=next==null?null:new RectF(next);
                autoFaceRegion=next==null?null:pointRegion(next.centerX(),next.centerY());
                repeatingBuilder=null;repeat();
            }
        }
        ui.faces(boxes);
    }
    private void clearAutoFace(){autoFace=null;autoFaceRegion=null;ui.faces(null);}

    private void rejectDetection(){rejectedDetection.add(lens);repeatingBuilder=null;clearAutoFace();}
    static RectF[] faceBoxes(Face[] faces,Rect crop){
        if(faces==null || faces.length==0 || crop==null || crop.isEmpty())return null;
        ArrayList<RectF> boxes=new ArrayList<>();
        for(Face face:faces){
            Rect r=new Rect(face.getBounds());
            if(!r.intersect(crop))continue;
            boxes.add(new RectF((r.left-crop.left)/(float)crop.width(),(r.top-crop.top)/(float)crop.height(),
                    (r.right-crop.left)/(float)crop.width(),(r.bottom-crop.top)/(float)crop.height()));
            if(boxes.size()==5)break;
        }
        return boxes.toArray(new RectF[0]);
    }
    private void readMeter(TotalCaptureResult result){
        CaptureResult sensor=sensorResult(result);
        if(sensor!=null)pro.read(sensor);
        if(useFacePriority())readFaceMode(sensor);
        LensReport next=new LensReport(lens,zoom,result);
        boolean stable=reading!=null && Objects.equals(reading.moduleId,next.moduleId)
                && Math.abs(reading.opticalMm-next.opticalMm)<.6f
                && Math.abs(reading.physicalViewMm-next.physicalViewMm)<Math.max(1f,next.physicalViewMm*.05f);
        readingsAtZoom=stable?readingsAtZoom+1:1;reading=next;
        ui.meterChanged();
    }
    String manualLabel(){
        float max=focusLimit();
        if(Float.isNaN(manualDistance)||max<=0)return "";
        Integer calibration=lens.c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION);
        if(calibration==null || calibration==CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED)
            return String.format(Locale.CHINA,"手动焦点 %d%%",Math.round(100*manualDistance/max));
        return manualDistance<.001f?"手动焦点 ∞":String.format(Locale.CHINA,"手动焦点 约 %.2f m",1f/manualDistance);
    }
    void cancelManualProbe(){manualProbe=null;pendingFocusSteps=0;}
    void leaveManualFocus(){
        cancelManualProbe();
        if(!Float.isNaN(manualDistance)){manualDistance=Float.NaN;repeatingBuilder=null;repeat();}
    }
    private void setDistance(float start,float steps){
        if(focusTag!=null){cancelTrigger();clearFocus();}
        clearAutoFace();
        float max=focusLimit();
        float next=Math.max(0,Math.min(max,start+steps*max/50f));
        if(manualDistance==next)return;
        if(Float.isNaN(manualDistance))repeatingBuilder=null;
        manualDistance=next;
        if(repeatingBuilder!=null){
            repeatingBuilder.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF);
            repeatingBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE,manualDistance);
        }
        repeat();ui.controlsChanged();
    }
    void turnFocus(float steps){
        if(!canFocus()||focusLimit()<=0)return;
        if(!Float.isNaN(manualDistance)){setDistance(manualDistance,steps);return;}
        pendingFocusSteps+=steps;
        if(manualProbe!=null)return;
        final Object token=new Object();manualProbe=token;
        try{
            session.capture(build(preview()),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest r,TotalCaptureResult result){
                    if(manualProbe!=token)return;
                    float delta=pendingFocusSteps;cancelManualProbe();
                    if(!canFocus()||s!=session)return;
                    CaptureResult sensor=sensorResult(result);
                    Float measured=sensor==null?null:sensor.get(CaptureResult.LENS_FOCUS_DISTANCE);
                    setDistance(measured==null?0f:measured,delta);
                }
                @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest r,CaptureFailure why){
                    if(manualProbe==token)cancelManualProbe();
                }
            },main);
        }catch(Exception e){cancelManualProbe();ui.cameraError("读取焦点失败："+reason(e));}
    }
    boolean exposureSupported(){
        return lens!=null && lens.evRange!=null && lens.evRange.getUpper()>lens.evRange.getLower() && lens.evStep>0;
    }
    private int exposureIndex(){return lens.evRange.clamp(Math.round(desiredEv/lens.evStep));}
    float exposureEv(){return exposureSupported()?exposureIndex()*lens.evStep:0;}
    void turnExposure(float steps){
        if(!canFocus()||!exposureSupported()||pro.fixed())return;
        int before=exposureIndex();
        desiredEv=Math.max(lens.evStep*lens.evRange.getLower(),Math.min(lens.evStep*lens.evRange.getUpper(),desiredEv+steps/3f));
        if(before!=exposureIndex())updateExposure();
    }
    private void updateExposure(){
        if(repeatingBuilder!=null && exposureSupported())
            repeatingBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,exposureIndex());
        repeat();ui.controlsChanged();
    }
    void resetExposure(){desiredEv=0;updateExposure();}
    private static Rect crop(CameraCharacteristics c,float magnification){
        Rect a=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);if(a==null)return null;
        float z=Math.max(1,magnification);int w=Math.max(1,Math.round(a.width()/z)),h=Math.max(1,Math.round(a.height()/z));
        return new Rect(a.centerX()-w/2,a.centerY()-h/2,a.centerX()-w/2+w,a.centerY()-h/2+h);
    }
    private Rect cropRegion(){
        if(lens.parent!=null || lens.explicitFocal()&&!lens.halIntermediate(zoom))return crop(lens.c,lens.residual(zoom));
        return crop(lens.c,lens.c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)==null?zoom/lens.base:1);
    }
    private CaptureResult sensorResult(TotalCaptureResult result){
        return lens.parent==null?result:result.getPhysicalCameraResults().get(lens.id);
    }
    private CaptureRequest.Builder newRequest(int template)throws CameraAccessException{
        if(lens.parent==null || lens.physicalKeys.isEmpty())return device.createCaptureRequest(template);
        return device.createCaptureRequest(template,Collections.singleton(lens.id));
    }
    private <T> void copyControl(CaptureRequest.Builder b,CaptureRequest.Key<T> key){
        T value=b.get(key);if(value!=null)b.setPhysicalCameraKey(key,value,lens.id);
    }
    private CaptureRequest build(CaptureRequest.Builder b){
        if(lens.parent!=null)for(CaptureRequest.Key<?> k:lens.physicalKeys){
            if(k.equals(CaptureRequest.LENS_FOCAL_LENGTH) || k.equals(CaptureRequest.CONTROL_ZOOM_RATIO) || k.equals(CaptureRequest.SCALER_CROP_REGION)
                    || k.equals(CaptureRequest.CONTROL_AF_REGIONS) || k.equals(CaptureRequest.CONTROL_AE_REGIONS))continue;
            if(k.equals(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE) && (lens.advertisedFps==null ||
                    !Arrays.asList(lens.advertisedFps).contains(b.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE))))continue;
            copyControl(b,k);
        }
        return b.build();
    }
    private void setRegion(CaptureRequest.Builder b,CaptureRequest.Key<MeteringRectangle[]> key,MeteringRectangle[] region){
        if(lens.parent==null){b.set(key,region);return;}
        if(lens.physicalKeys.contains(key))b.setPhysicalCameraKey(key,region,lens.id);
        CameraCharacteristics parent=lens.parent.c;
        Integer count=parent.get(key.equals(CaptureRequest.CONTROL_AF_REGIONS)?
                CameraCharacteristics.CONTROL_MAX_REGIONS_AF:CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
        Rect from=cropRegion(),to=crop(parent,parent.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)==null?lens.ownerZoom(zoom):1f);
        if(count==null || count==0 || from==null || to==null)return;
        MeteringRectangle r=region[0];
        float sx=to.width()/(float)from.width(),sy=to.height()/(float)from.height();
        int w=Math.max(1,Math.min(to.width(),Math.round(r.getWidth()*sx)));
        int h=Math.max(1,Math.min(to.height(),Math.round(r.getHeight()*sy)));
        int x=Math.max(to.left,Math.min(to.right-w,to.left+Math.round((r.getX()-from.left)*sx)));
        int y=Math.max(to.top,Math.min(to.bottom-h,to.top+Math.round((r.getY()-from.top)*sy)));
        b.set(key,new MeteringRectangle[]{new MeteringRectangle(x,y,w,h,r.getMeteringWeight())});
    }
    private void controls(CaptureRequest.Builder b,boolean preview){
        // FACE_PRIORITY performs camera-side 3A even without returning face landmarks or preview frames to the app.
        if(useFacePriority()){
            b.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_USE_SCENE_MODE);
            b.set(CaptureRequest.CONTROL_SCENE_MODE,CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY);
        }else b.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
        if(preview && lens.faceDetect!=0 && !rejectedDetection.contains(lens))
            b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE,displayFaces()?lens.faceDetect:CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF);
        if(Float.isNaN(manualDistance))b.set(CaptureRequest.CONTROL_AF_MODE,focusTag==null?afMode():scanMode);
        else{
            b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE,manualDistance);
        }
        pro.apply(b,preview,streamLimit>0?Math.min(frameLimit(),streamLimit):frameLimit());
        if(exposureSupported()&&!pro.fixed())b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,exposureIndex());
        applyZoom(b);
        if(preview && fps!=null)b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,fps);
        MeteringRectangle[] region=focusRegion!=null?focusRegion:autoFaceRegion;
        if(region!=null){
            Integer af=lens.c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF),ae=lens.c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            if(af!=null&&af>0)setRegion(b,CaptureRequest.CONTROL_AF_REGIONS,region);
            if(ae!=null&&ae>0)setRegion(b,CaptureRequest.CONTROL_AE_REGIONS,region);
        }
        if(pro.regions && pro.metering!=0 && !pro.fixed()){
            Rect crop=cropRegion();
            if(crop!=null){
                boolean spot=pro.metering==2;
                int size=Math.max(1,Math.round(Math.min(crop.width(),crop.height())*(spot?.08f:.55f)));
                int x=Math.min(crop.right-size,Math.max(crop.left,crop.left+Math.round((spot?meterX:.5f)*crop.width())-size/2));
                int y=Math.min(crop.bottom-size,Math.max(crop.top,crop.top+Math.round((spot?meterY:.5f)*crop.height())-size/2));
                setRegion(b,CaptureRequest.CONTROL_AE_REGIONS,new MeteringRectangle[]{new MeteringRectangle(x,y,size,size,1000)});
            }
        }
    }
    private void applyZoom(CaptureRequest.Builder b){
        CameraCatalog.Lens owner=lens.parent==null?lens:lens.parent;
        Range<Float> range=owner.c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        float target=lens.targetMm(zoom);
        float ownerZoom=lens.ownerZoom(zoom);
        if(lens.parent==null&&lens.explicitFocal()&&!lens.halIntermediate(zoom)){
            b.set(CaptureRequest.LENS_FOCAL_LENGTH,lens.optical.stop(target));
            if(range!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,1f);
            Rect rect=cropRegion();if(rect!=null)b.set(CaptureRequest.SCALER_CROP_REGION,rect);
            return;
        }
        if(range!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,range.clamp(ownerZoom));
        else{Rect rect=crop(owner.c,ownerZoom);if(rect!=null)b.set(CaptureRequest.SCALER_CROP_REGION,rect);}
        if(lens.parent==null)return;
        if(lens.explicitFocal())b.setPhysicalCameraKey(CaptureRequest.LENS_FOCAL_LENGTH,lens.optical.stop(target),lens.id);
        if(lens.physicalCrop){
            Rect rect=cropRegion();if(rect!=null)b.setPhysicalCameraKey(CaptureRequest.SCALER_CROP_REGION,rect,lens.id);
        }
        if(lens.physicalZoom){
            Range<Float> physicalRange=lens.c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if(physicalRange!=null)b.setPhysicalCameraKey(CaptureRequest.CONTROL_ZOOM_RATIO,physicalRange.clamp(lens.physicalCrop?1f:lens.residual(zoom)),lens.id);
        }
    }
    private CaptureRequest.Builder preview() throws CameraAccessException{
        CaptureRequest.Builder b=newRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(previewTarget());controls(b,true);return b;
    }
    private void repeat(){
        if(!ready())return;
        if(portrait!=null){
            try{portrait.repeat();}catch(Exception e){ui.portraitError(reason(e));}
            return;
        }
        try{
            if(repeatingBuilder==null)repeatingBuilder=preview();
            else applyZoom(repeatingBuilder);
            repeatingBuilder.setTag(focusTag);
            repeatingRequest=build(repeatingBuilder);
            submitPreview();
            previewChangedAt=SystemClock.uptimeMillis();
        }catch(Exception e){
            if(followingPoint && focusState==Focus.SCANNING && canFocus()){
                followingPoint=false;scanMode=activeMode();beginActiveScan();return;
            }
            if(subjectTracking && !halfHeld){stopSubject();ui.notice("此镜头拒绝连续区域追焦");return;}
            if(displayFaces()){rejectDetection();repeat();return;}
            if(backOffFastRange()){repeat();ui.changed();return;}
            if(useFacePriority()){rejectedFace.add(lens);repeatingBuilder=null;repeat();return;}
            if(lens.parent==null||!ui.routeRejected())fail("取景中断："+reason(e));
        }
    }
    private final CameraCaptureSession.CaptureCallback focusResults=new CameraCaptureSession.CaptureCallback(){
        @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest r,CaptureFailure failure){
            if(s!=session || r.getTag()!=focusTag || focusState!=Focus.SCANNING || !canFocus())return;
            if(followingPoint){
                followingPoint=false;scanMode=activeMode();beginActiveScan();
            }else if(Objects.equals(r.get(CaptureRequest.CONTROL_AF_TRIGGER),CaptureRequest.CONTROL_AF_TRIGGER_START))
                finishScan(Focus.UNKNOWN);
        }
        @Override public void onCaptureProgressed(CameraCaptureSession s,CaptureRequest r,CaptureResult partial){
            if(lens!=null && lens.parent==null)readFocus(s,r,partial,false);
        }
        @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest request,TotalCaptureResult result){
            if(s!=session || focusState!=Focus.SCANNING || request.getTag()!=focusTag)return;
            CaptureResult focus=sensorResult(result);
            if(lens.parent!=null && (focus==null || focus.get(CaptureResult.CONTROL_AF_STATE)==null)
                    && lens.id.equals(result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)))focus=result;
            if(focus!=null)readFocus(s,request,focus,focus!=result);
        }
    };
    private void readFocus(CameraCaptureSession s,CaptureRequest request,CaptureResult focus,boolean physical){
        if(s!=session || focusState!=Focus.SCANNING || request.getTag()!=focusTag)return;
        Integer mode=focus.get(CaptureResult.CONTROL_AF_MODE);
        if(!faceHalf && mode!=null && mode!=scanMode)return;
        Integer state=focus.get(CaptureResult.CONTROL_AF_STATE);
        if(state==null)return;
        if(followingPoint){
            if(state==CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED){
                RegionMatch match=reportedPoint(request,focus,physical);
                Integer lensState=focus.get(CaptureResult.LENS_STATE);
                if(match==RegionMatch.OTHER || Objects.equals(lensState,CaptureResult.LENS_STATE_MOVING)){
                    passiveScan=Objects.equals(lensState,CaptureResult.LENS_STATE_MOVING);
                    firstFocusedFrame=-1;return;
                }
                // Partial and total results can describe the same exposure. Count distinct frames.
                if(passiveScan || match==RegionMatch.TARGET && Objects.equals(lensState,CaptureResult.LENS_STATE_STATIONARY)
                        || firstFocusedFrame>=0 && focus.getFrameNumber()>firstFocusedFrame)finishScan(Focus.LOCKED);
                else firstFocusedFrame=focus.getFrameNumber();
            }else{
                firstFocusedFrame=-1;
                boolean finishedSearch=passiveScan && state==CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED;
                passiveScan=state==CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN;
                if(finishedSearch || state==CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED && SystemClock.uptimeMillis()-focusStarted>=POINT_RESPONSE_MS)
                    fallbackFocus();
            }
            return;
        }
        if(state==CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED)finishScan(Focus.LOCKED);
        else if(state==CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)finishScan(Focus.MISSED);
    }
    private enum RegionMatch {TARGET, UNKNOWN, OTHER}
    private RegionMatch reportedPoint(CaptureRequest request,CaptureResult result,boolean physical){
        MeteringRectangle[] actual=result.get(CaptureResult.CONTROL_AF_REGIONS);
        if(actual==null)return RegionMatch.UNKNOWN;
        MeteringRectangle[] wanted=physical?focusRegion:request.get(CaptureRequest.CONTROL_AF_REGIONS);
        if(wanted==null || wanted.length==0)return RegionMatch.UNKNOWN;
        Rect target=wanted[0].getRect();
        for(MeteringRectangle region:actual){
            Rect returned=region.getRect();
            if(region.getMeteringWeight()>0 && returned.contains(target.centerX(),target.centerY()))
                return returned.width()<=2*target.width() && returned.height()<=2*target.height()?RegionMatch.TARGET:RegionMatch.UNKNOWN;
        }
        return RegionMatch.OTHER;
    }
    private void announce(Focus next){
        if(focusState!=next || next==Focus.SCANNING){focusState=next;ui.focusStatus(next);}
    }
    private void clearFocus(){
        main.removeCallbacks(focusTimeout);main.removeCallbacks(unlockFocus);main.removeCallbacks(fallbackFocus);
        if(subjectTracking){subjectTracking=false;automaticSubject=false;ui.trackingEnded();}
        followingPoint=activeTrigger=passiveScan=false;firstFocusedFrame=-1;
        halfHeld=false;touchTarget=false;faceHalf=false;focusRegion=null;focusTag=null;repeatingBuilder=null;announce(Focus.IDLE);
    }
    private void startScan() throws CameraAccessException{
        CaptureRequest.Builder b=preview();
        b.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START);
        b.setTag(focusTag);
        session.capture(build(b),focusResults,main);
        activeTrigger=true;
        b.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
        repeatingBuilder=b;
    }
    private void cancelTrigger(){
        if(!activeTrigger || focusTag==null||!ready()||session==null)return;
        try{
            CaptureRequest.Builder cancel=repeatingBuilder!=null?repeatingBuilder:preview();
            cancel.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            CaptureRequest request=build(cancel);
            cancel.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            session.capture(request,null,main);
        }
        catch(Exception e){Log.w("ChromaAF","Could not cancel prior AF scan",e);}
    }
    boolean holdTouchFocus(){
        if(!canFocus() || !touchTarget)return false;
        if(focusState==Focus.UNSUPPORTED || focusState==Focus.REJECTED)return false;
        main.removeCallbacks(unlockFocus);halfHeld=true;touchTarget=false;
        if(portrait!=null && portrait.canTriggerPoint() && (portrait.followingPoint() || focusState==Focus.MISSED || focusState==Focus.UNKNOWN)){
            focusStarted=SystemClock.uptimeMillis();focusTiming="";
            triggerPortraitPoint(portrait.followingPoint());return true;
        }
        if(portrait==null && (followingPoint || focusState==Focus.MISSED || focusState==Focus.UNKNOWN)){
            if(!followingPoint)cancelTrigger();
            focusStarted=SystemClock.uptimeMillis();focusTiming="";
            followingPoint=false;beginActiveScan();return true;
        }
        Log.i("ChromaAF","half reuse "+focusState);
        ui.focusStatus(focusState);return true;
    }
    void focusAt(float nx,float ny,boolean halfPress){
        if(!canFocus())return;
        stopSubject();
        focusStarted=SystemClock.uptimeMillis();focusTiming="";
        if(portrait!=null){
            main.removeCallbacks(unlockFocus);main.removeCallbacks(focusTimeout);
            halfHeld=halfPress;touchTarget=!halfPress && portrait.focusRegion;
            Object tag=new Object();focusTag=tag;
            try{
                Focus submitted=portrait.focus(nx,ny,halfPress,result->{
                    if(focusTag==tag)portraitFocusStatus(result);
                });
                portraitFocusStatus(submitted);
            }catch(CameraAccessException|RuntimeException e){
                Log.w("ChromaAF","Portrait focus request failed",e);rejectPortraitFocus();
            }
            return;
        }
        boolean useAutomaticTarget=halfPress && useFacePriority();
        CaptureRequest.Builder previousPreview=Float.isNaN(manualDistance) && !activeTrigger?repeatingBuilder:null;
        if(halfPress && autoFace!=null){nx=autoFace.centerX();ny=autoFace.centerY();}
        clearAutoFace();meterX=nx;meterY=ny;
        cancelManualProbe();
        if(!Float.isNaN(manualDistance)){manualDistance=Float.NaN;ui.controlsChanged();}
        // A START while the previous AUTO scan is active can be ignored by the lens.
        cancelTrigger();activeTrigger=false;
        main.removeCallbacks(unlockFocus);main.removeCallbacks(focusTimeout);main.removeCallbacks(fallbackFocus);
        halfHeld=halfPress;touchTarget=!halfPress;faceHalf=useAutomaticTarget;focusTag=new Object();focusRegion=null;repeatingBuilder=null;
        int[] modes=lens.c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        followingPoint=!halfPress && canAimRegion() && contains(modes,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        passiveScan=false;firstFocusedFrame=-1;
        scanMode=followingPoint?CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE:faceHalf?afMode():activeMode();
        if(!faceHalf)focusRegion=pointRegion(nx,ny);
        Log.i("ChromaAF",(halfPress?"half":"tap")+" lens="+lens.id+" mode="+scanMode+" roi="+Arrays.toString(focusRegion));
        if(scanMode==CaptureRequest.CONTROL_AF_MODE_OFF){
            announce(Focus.UNSUPPORTED);repeat();scheduleUnlock();return;
        }
        if(followingPoint){
            // The session and stream targets are the same. Reuse the preview template
            // so moving the focus point does not need a synchronous template request.
            if(previousPreview!=null){
                try{controls(previousPreview,true);repeatingBuilder=previousPreview;}
                catch(IllegalArgumentException e){repeatingBuilder=null;}
            }
            announce(Focus.SCANNING);repeat();
            if(followingPoint && focusState==Focus.SCANNING){
                main.postDelayed(fallbackFocus,POINT_RESPONSE_MS);main.postDelayed(focusTimeout,AF_TIMEOUT_MS);
            }
        }else beginActiveScan();
    }
    private MeteringRectangle[] pointRegion(float nx,float ny){
        Rect a=cropRegion();
        if(a!=null){
            int d=Math.max(1,Math.min(a.width(),a.height())/8);
            int x=Math.min(a.right-d,Math.max(a.left,a.left+Math.round(nx*a.width())-d/2));
            int y=Math.min(a.bottom-d,Math.max(a.top,a.top+Math.round(ny*a.height())-d/2));
            return new MeteringRectangle[]{new MeteringRectangle(x,y,d,d,850)};
        }
        return null;
    }
    private boolean supportsSubject(){
        if(portrait!=null)return portrait.canTrack();
        int mode=afMode();
        return (mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE || mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) && canAimRegion();
    }
    int sessionId(){return epoch;}
    boolean autoSupported(){return lens!=null && supportsSubject();}
    boolean autoAllowed(){
        // A recognition result may have been computed before a tap, grip lock, or manual adjustment.
        return canFocus() && !halfHeld && Float.isNaN(manualDistance) && manualProbe==null
                && (focusTag==null || automaticSubject) && autoSupported();
    }
    boolean followAutomatic(float x,float y){
        if(!autoAllowed())return false;
        if(!automaticSubject)return beginSubject(x,y,true);
        moveSubject(x,y);return automaticSubject;
    }
    void stopAutomatic(){if(automaticSubject)stopSubject();}
    boolean startSubject(float x,float y){return beginSubject(x,y,false);}
    private boolean beginSubject(float x,float y,boolean automatic){
        if(!canFocus() || !supportsSubject())return false;
        int mode=afMode();
        if(portrait!=null)portrait.cancelFocus();else cancelTrigger();
        cancelManualProbe();clearFocus();manualDistance=Float.NaN;clearAutoFace();
        subjectTracking=true;automaticSubject=automatic;touchTarget=true;focusTag=new Object();scanMode=mode;followingPoint=true;
        trackedX=x;trackedY=y;applySubject();ui.controlsChanged();return subjectTracking;
    }
    void moveSubject(float x,float y){
        if(!subjectTracking)return;
        trackedX=x;trackedY=y;
        if(halfHeld || busy() || Math.hypot(x-meterX,y-meterY)<.018)return;
        applySubject();
    }
    private void applySubject(){
        meterX=trackedX;meterY=trackedY;touchTarget=true;followingPoint=true;
        if(portrait!=null){
            final Object tag=focusTag;
            try{portrait.track(meterX,meterY,state->{if(focusTag==tag && halfHeld)portraitFocusStatus(state);});}
            catch(CameraAccessException|RuntimeException ex){stopSubject();ui.notice("系统人像未接受连续追焦区域");}
        }else{
            focusRegion=pointRegion(meterX,meterY);
            if(repeatingBuilder!=null)controls(repeatingBuilder,true);
            repeat();
        }
    }
    void stopSubject(){if(subjectTracking)endFocus();}
    private boolean canAimRegion(){
        Integer regions=lens.c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
        if(regions==null || regions==0 || cropRegion()==null)return false;
        if(lens.parent==null || lens.physicalKeys.contains(CaptureRequest.CONTROL_AF_REGIONS))return true;
        Integer parentRegions=lens.parent.c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
        return parentRegions!=null && parentRegions>0;
    }
    private int activeMode(){
        int[] modes=lens.c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if(contains(modes,CaptureRequest.CONTROL_AF_MODE_AUTO))return CaptureRequest.CONTROL_AF_MODE_AUTO;
        if(contains(modes,CaptureRequest.CONTROL_AF_MODE_MACRO))return CaptureRequest.CONTROL_AF_MODE_MACRO;
        return afMode();
    }
    private void fallbackFocus(){
        if(portrait!=null){
            if(!portrait.followingPoint() || !canFocus() || focusState!=Focus.SCANNING)return;
            if(portrait.movingToPoint())main.postDelayed(fallbackFocus,200);
            else triggerPortraitPoint(false);
            return;
        }
        if(!followingPoint || !canFocus() || focusState!=Focus.SCANNING)return;
        if(passiveScan){main.postDelayed(fallbackFocus,200);return;}
        followingPoint=false;scanMode=activeMode();beginActiveScan();
    }
    private void triggerPortraitPoint(boolean lockContinuous){
        try{portraitFocusStatus(portrait.triggerPoint(lockContinuous));}
        catch(CameraAccessException|RuntimeException e){Log.w("ChromaAF","Portrait AF trigger",e);rejectPortraitFocus();}
    }
    private void beginActiveScan(){
        main.removeCallbacks(fallbackFocus);main.removeCallbacks(focusTimeout);
        focusTag=new Object();announce(Focus.SCANNING);
        try{
            startScan();
            repeat();
            if(focusState==Focus.SCANNING)main.postDelayed(focusTimeout,AF_TIMEOUT_MS);
        }catch(Exception e){
            Log.w("ChromaAF","AF trigger failed",e);finishScan(Focus.UNKNOWN);
        }
    }
    private void finishScan(Focus result){
        if(focusState!=Focus.SCANNING && !(portrait!=null && focusState==Focus.UNKNOWN))return;
        main.removeCallbacks(focusTimeout);main.removeCallbacks(fallbackFocus);
        boolean continuous=portrait==null?followingPoint:portrait.followingPoint();
        focusTiming=(portrait==null?"":"人像 · ")+(continuous?"区域连续对焦":"对焦回报")+" · "+(SystemClock.uptimeMillis()-focusStarted)+" ms";
        announce(result);
        // Stop requesting per-frame AF callbacks once the lens has answered.
        if(portrait==null)refreshPreviewCallback();
        else if(result!=Focus.UNKNOWN)portrait.stopFocusResults();
        scheduleUnlock();
    }
    private void portraitFocusStatus(Focus state){
        if(state==Focus.REJECTED){rejectPortraitFocus();return;}
        if(state==Focus.LOCKED || state==Focus.MISSED){finishScan(state);return;}
        main.removeCallbacks(focusTimeout);focusState=state;ui.focusStatus(state);
        main.removeCallbacks(fallbackFocus);
        if(state==Focus.SCANNING){
            main.postDelayed(focusTimeout,AF_TIMEOUT_MS);
            if(portrait.followingPoint())main.postDelayed(fallbackFocus,POINT_RESPONSE_MS);
        }
        else scheduleUnlock();
    }
    private void rejectPortraitFocus(){
        main.removeCallbacks(focusTimeout);touchTarget=false;
        portrait.cancelFocus();announce(Focus.REJECTED);
        if(ticket==null)repeat();
        scheduleUnlock();
    }
    void releaseHalf(){
        boolean held=halfHeld;halfHeld=false;
        if(held && subjectTracking){if(!busy())resumeSubject();return;}
        if(focusState!=Focus.SCANNING && focusState!=Focus.IDLE)scheduleUnlock();
    }
    private void resumeSubject(){
        if(portrait!=null)portrait.cancelFocus();else cancelTrigger();
        main.removeCallbacks(fallbackFocus);main.removeCallbacks(focusTimeout);
        activeTrigger=false;announce(Focus.IDLE);focusTag=new Object();repeatingBuilder=null;applySubject();
    }
    private void scheduleUnlock(){
        if(subjectTracking)return;
        main.removeCallbacks(unlockFocus);
        if(!halfHeld && ticket==null && !(portrait!=null && touchTarget))main.postDelayed(unlockFocus,touchTarget?TOUCH_TARGET_MS:1300);
    }
    private void endFocus(){
        if(focusTag==null)return;
        if(portrait!=null)portrait.cancelFocus();else cancelTrigger();
        clearFocus();repeat();
    }
    void shoot(PhotoStore.Shot s){
        if(!ready()||busy())return;
        if(!room(s.raw)){ui.notice("上一张照片正在保存");return;}
        slot=saves.reserve(rawBytes(s.raw),s.proof);
        if(slot==null){ui.cameraError("保存队列已满，请稍候");return;}
        cancelManualProbe();
        main.removeCallbacks(unlockFocus);
        captureNow(s);
    }
    private boolean allowZsl(PhotoStore.Shot shot){
        return lens.zsl && !rejectedZsl.contains(lens) && !shot.raw && !maximumPixels()
                && pro.iso==0 && pro.time==0 && pro.kelvin==0 && pro.wb==CaptureRequest.CONTROL_AWB_MODE_AUTO
                && Float.isNaN(manualDistance) && focusTag==null && SystemClock.uptimeMillis()-previewChangedAt>=250;
    }
    private static Rect scaled(Rect r,Rect from,Rect to){
        float x=(float)to.width()/from.width(),y=(float)to.height()/from.height();
        return new Rect(to.left+Math.round((r.left-from.left)*x),to.top+Math.round((r.top-from.top)*y),
                to.left+Math.round((r.right-from.left)*x),to.top+Math.round((r.bottom-from.top)*y));
    }
    private <T> T setting(CaptureRequest.Builder b,CaptureRequest.Key<T> k,String id){
        return id==null?b.get(k):lens.physicalKeys.contains(k)?b.getPhysicalCameraKey(k,id):null;
    }
    private <T> void setting(CaptureRequest.Builder b,CaptureRequest.Key<T> k,String id,T value){
        if(id==null)b.set(k,value);else b.setPhysicalCameraKey(k,value,id);
    }
    private void maximumCoordinates(CaptureRequest.Builder b,CameraCharacteristics c,String id){
        Rect from=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE),to=c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION);
        if(from==null || to==null || from.equals(to))return;
        Rect current=setting(b,CaptureRequest.SCALER_CROP_REGION,id);
        if(current!=null && !current.isEmpty())setting(b,CaptureRequest.SCALER_CROP_REGION,id,scaled(current,from,to));
        for(CaptureRequest.Key<MeteringRectangle[]> key:Arrays.asList(CaptureRequest.CONTROL_AF_REGIONS,CaptureRequest.CONTROL_AE_REGIONS)){
            MeteringRectangle[] regions=setting(b,key,id);if(regions==null)continue;
            MeteringRectangle[] out=regions.clone();
            for(int i=0;i<regions.length;i++)if(regions[i].getMeteringWeight()>0)
                out[i]=new MeteringRectangle(scaled(regions[i].getRect(),from,to),regions[i].getMeteringWeight());
            setting(b,key,id,out);
        }
    }
    private void captureNow(PhotoStore.Shot s){
        final boolean faceShot=portrait==null && useFacePriority();
        final Ticket t=new Ticket(s);ticket=t;main.removeCallbacks(unlockFocus);
        try{
            if(portrait!=null){
                t.submitted=SystemClock.elapsedRealtimeNanos();
                portrait.capture(jpg.reader.getSurface(),s.degrees,()->{if(ticket==t)abortShot("系统人像拍摄失败，请重试");});
                main.postDelayed(timeout,20000);saves.protect(slot);ui.changed();return;
            }
            CaptureRequest.Builder b=newRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);controls(b,false);
            if(maximumPixels() && Build.VERSION.SDK_INT>=31){
                b.set(CaptureRequest.SENSOR_PIXEL_MODE,CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION);
                maximumCoordinates(b,lens.parent==null?lens.c:lens.parent.c,null);
                if(lens.parent!=null)maximumCoordinates(b,lens.c,lens.id);
            }
            b.addTarget(jpg.reader.getSurface());if(s.raw)b.addTarget(raw.reader.getSurface());
            b.set(CaptureRequest.JPEG_ORIENTATION,s.degrees);b.set(CaptureRequest.JPEG_QUALITY,(byte)95);
            t.zsl=allowZsl(s);
            CameraCaptureSession.CaptureCallback callback=new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureStarted(CameraCaptureSession session,CaptureRequest req,long timestamp,long frame){
                    if(t==ticket)t.startCallback=SystemClock.elapsedRealtimeNanos();
                }
                @Override public void onCaptureSequenceAborted(CameraCaptureSession session,int sequence){
                    if(t==ticket)abortShot("拍摄已中断，可重新按快门");
                }
                @Override public void onCaptureCompleted(CameraCaptureSession session,CaptureRequest req,TotalCaptureResult result){
                    if(t==ticket){t.result=result;dispatch();}
                }
                @Override public void onCaptureFailed(CameraCaptureSession session,CaptureRequest req,CaptureFailure why){if(t==ticket)captureFailed(t,"相机未完成曝光",faceShot);}
            };
            try{submitStill(b,t,callback);}
            catch(IllegalArgumentException rejected){
                // A synchronously rejected request was never queued. Retry the same press once.
                if(!t.zsl)throw rejected;
                rejectedZsl.add(lens);t.zsl=false;submitStill(b,t,callback);
            }
            main.postDelayed(timeout,15000+pro.time/1_000_000L);saves.protect(slot);ui.changed();
        }catch(Exception e){if(portrait!=null)abortShot("人像拍摄失败："+reason(e));else captureFailed(t,"拍摄失败："+reason(e),faceShot);}
    }
    private void submitStill(CaptureRequest.Builder b,Ticket t,CameraCaptureSession.CaptureCallback callback)throws CameraAccessException{
        if(lens.zsl)b.set(CaptureRequest.CONTROL_ENABLE_ZSL,t.zsl);
        CaptureRequest request=build(b);
        t.submitted=SystemClock.elapsedRealtimeNanos();
        session.capture(request,callback,main);
    }
    private void captureFailed(Ticket t,String why,boolean faceShot){
        if(t.zsl){
            rejectedZsl.add(lens);abortShot(why+"，此镜头已切换到直接曝光，请重拍");return;
        }
        stillRejected(why,faceShot);
    }
    private void stillRejected(String why,boolean faceShot){
        closeCamera();
        if(faceShot){
            rejectedFace.add(lens);ui.cameraError(why+"，已切回普通对焦，请重拍");ui.changed();openIfReady();return;
        }
        if(ui.sizeRejected(true))return;
        ui.cameraError(why);ui.changed();openIfReady();
    }
    private void abortShot(String why){
        if(ticket==null)return;
        closeCamera();ui.cameraError(why);ui.changed();openIfReady();
    }
    private void imageAvailable(CaptureStream stream,boolean isRaw,int gen){
        if(epoch!=gen)return;
        CaptureStream.Frame frame=null;
        try{
            frame=stream.acquire();if(frame==null||ticket==null)return;
            if(isRaw){
                if(!ticket.shot.raw||ticket.raw!=null)return;
                ticket.raw=frame;
            }else{
                if(ticket.jpeg!=null)return;
                ticket.jpeg=frame;ticket.jpegArrived=SystemClock.elapsedRealtimeNanos();
            }
            frame=null;dispatch();
        }catch(Exception e){abortShot("读取照片失败："+reason(e));}
        finally{if(frame!=null)frame.close();}
    }
    private void dispatch(){
        Ticket t=ticket;
        if(t==null||t.jpeg==null||(portrait==null&&t.result==null)||(t.shot.raw&&t.raw==null))return;
        if(portrait!=null){
            // BOKEH can deliver a processed JPEG without capture-result metadata (notably API 31/32).
            main.removeCallbacks(timeout);ticket=null;SaveQueue.Slot accepted=slot;slot=null;
            String note="系统人像 · ID "+lens.id+" · "+(portrait.adjustable?"虚化强度 "+portrait.strength:"自动虚化")
                    +"\nJPEG 请求 "+PhotoSizes.dimensions(jpegSize);
            saves.submit(accepted,t.shot,t.jpeg,null,null,lens.c,note+"\n"+t.timing(lens.c,null),null);
            if(draining){closeCamera();openIfReady();}
            else if(!halfHeld){if(subjectTracking){if(!touchTarget)resumeSubject();else moveSubject(trackedX,trackedY);}else endFocus();}
            ui.changed();return;
        }
        CaptureResult sensor=sensorResult(t.result);
        if(t.shot.raw && sensor==null){
            closeCamera();ui.cameraError("物理 RAW 未返回曝光元数据，请重拍");
            if(!ui.routeRejected()){ui.changed();openIfReady();}return;
        }
        Long timestamp=sensor==null?null:sensor.get(CaptureResult.SENSOR_TIMESTAMP);
        if(t.shot.raw && (timestamp==null||t.raw.image.getTimestamp()!=timestamp)){abortShot("RAW 与曝光元数据时间不匹配");return;}
        main.removeCallbacks(timeout);ticket=null;
        SaveQueue.Slot accepted=slot;slot=null;
        LensReport report=new LensReport(lens,zoom,t.result);
        String note=report.detail+"\nJPEG 请求 "+PhotoSizes.dimensions(jpegSize)+"\n"+lens.pixels.limitsLabel(rawSize,t.shot.aspect);
        if(t.shot.raw && lens.logical)note+="\n逻辑相机输出 RAW，DNG 的物理来源未单独回报";
        saves.submit(accepted,t.shot,t.jpeg,t.raw,sensor,lens.c,note+(t.shot.raw?"\nJPEG + DNG":"\nJPEG")+"\n"+t.timing(lens.c,sensor),t.shot.proof?ui:null);
        if(draining){closeCamera();openIfReady();}
        else if(!halfHeld){if(subjectTracking){if(!touchTarget)resumeSubject();else moveSubject(trackedX,trackedY);}else endFocus();}
        ui.changed();
    }
    static String reason(Throwable e){return e.getMessage()!=null?e.getMessage():e.getClass().getSimpleName();}
}
