package dev.local.fieldcamera;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.camera2.CameraCharacteristics;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class CameraActivity extends Activity implements CameraEngine.Ui {
    private static final int PAPER=CameraStyle.BLACK, PANEL=CameraStyle.GRAPHITE, TEXT=CameraStyle.SILVER, MUTE=CameraStyle.MUTE, ACCENT=CameraStyle.AMBER;
    private static final String[] RATIOS={"原幅","4:3","3:2","16:9","1:1"};
    private static final float[] ASPECTS={0,4f/3,1.5f,16f/9,1};
    private static final long IDLE_MS=90000;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService writer=Executors.newSingleThreadExecutor();
    private CameraCatalog catalog;
    private CameraEngine engine;
    private SaveQueue saves;
    private enum Ring {ZOOM("变焦"), FOCUS("手动对焦"), EV("曝光补偿"), OFF("关闭");
        final String label;Ring(String label){this.label=label;}
    }
    private enum Dial {
        EV("循环曝光补偿"), FOCAL("循环常用焦段"), RATIO("循环画幅"), OFF("关闭");
        final String label;Dial(String label){this.label=label;}
    }
    private Dial dial;
    private Ring ring;
    private boolean reverseRing,highestPixels;
    private final Map<String,Set<Size>> rejectedSizes=new HashMap<>();
    private AlertDialog opticsDialog;
    private java.lang.ref.WeakReference<DialogDesk> dialogDesk=new java.lang.ref.WeakReference<>(null);
    private CameraStage.Grid grid;
    private boolean histogram,showProfessional;
    private ProPanel proPanel;
    private Set<String> selectedStops;
    private CameraStage stage;
    private Grip grip;
    private SubjectTracker tracker;
    private static final String PREF_AUTO_TRACK="auto_subject";
    private boolean autoWanted,autoFailed;
    private AutoTracker automatic;
    private long lastTap;
    private float tapX,tapY;
    private OrientationEventListener rotation;
    private PowerManager power;
    private SharedPreferences prefs;
    private CameraDesk root;
    private LinearLayout lenses,normalShelf,head,barrel,headerFormats,modeTabs;
    private ImageView brand;
    private ImageButton frameButton,settingsButton;
    private boolean whiteFrame;
    private View startGap,endGap;
    private CameraStyle.Meter meter;
    private FrameLayout shelf,dock;
    private Button proToggle,simpleToggle,pixelButton;
    private ImageButton lastButton;
    private Uri thumbnailUri;
    private int thumbnailGeneration;
    private Button moreStops;
    private float ringStops;
    private TextView hint,banner;
    private Button ratioButton,formatButton,lookButton,cover;
    private Shutter shutter;
    private ImageButton apertureButton;
    private ApertureIcon apertureIcon;
    private ParameterRuler apertureRuler;
    private LinearLayout portraitShelf;
    private TextView apertureLabel,automaticPortrait;
    private boolean probingPortrait,portraitNative;
    private int portraitProbe;
    private final ExecutorService portraitWorker=Executors.newSingleThreadExecutor();
    private List<PortraitMode.Options> portraitOptions;
    private LookStrip lookStrip;
    private boolean stripNative,resyncAfterCapture;
    private CameraCatalog.Lens returnLens;
    private Size returnJpeg,returnRaw;
    private float returnZoom,ringStrength;
    // Only the format picker writes this preference. A filter never chooses
    // an output stream. A rejected combination only affects this session.
    private static final String PREF_RAW="raw";
    private boolean resumed,idle,raw,loading,dead;
    private int thermal,orientation,ratio,lutGeneration;
    private boolean lowFps,liveWanted,liveReady,pendingHalf,halfKeyDown;
    private int highlightedLens=-1;
    private boolean openIntentHandled;
    private String lastFocus="";
    private float startBattery;
    private long foregroundStart;
    private static final long TRIAL_MS=5*60*1000L;
    private long trialStart;
    private int trialPeak,trialFps,trialRatio;
    private float trialBattery,trialZoom;
    private boolean trialLive,trialRaw,trialLow;
    private Cube trialTable;
    private final Runnable trialDone=()->endTrial("完成");
    private float zoom=1;
    private Cube table;
    private LookLibrary lookLibrary;
    private String lutId="",lutName="",error="";
    private final Runnable park=()->{if(resumed&&!engine.busy() && tracker==null){idle=true;syncCamera();changed();}else if(resumed)armIdle();};
    private final PowerManager.OnThermalStatusChangedListener heatListener=status->{
        thermal=status;if(trialStart!=0)trialPeak=Math.max(trialPeak,status);applyPreviewPolicy();syncCamera();changed();
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("camera",MODE_PRIVATE);
        lookLibrary=new LookLibrary(this,prefs);
        highestPixels=prefs.getBoolean("highest_frame_pixels",false);
        ratio=Math.max(0,Math.min(RATIOS.length-1,prefs.getInt("ratio",0)));
        lowFps=prefs.getBoolean("low_fps",false);raw=prefs.getBoolean(PREF_RAW,false);
        liveWanted=prefs.getBoolean("live_preview",true);
        histogram=prefs.getBoolean("histogram",false);
        showProfessional=prefs.getBoolean("pro_sidebar",true);
        try{grid=CameraStage.Grid.valueOf(prefs.getString("grid","OFF"));}catch(IllegalArgumentException e){grid=CameraStage.Grid.OFF;}
        selectedStops=prefs.getStringSet("focal_stops",null);
        try{ring=Ring.valueOf(prefs.getString("ring","ZOOM"));}catch(IllegalArgumentException e){ring=Ring.ZOOM;}
        try{dial=Dial.valueOf(prefs.getString("grip_dial","EV"));}catch(IllegalArgumentException e){dial=Dial.EV;}
        reverseRing=prefs.getBoolean("reverse_ring",false);
        makePage();
        saves=SaveQueue.get(this);saves.observer=this;
        engine=new CameraEngine(this,stage.surface.getHolder(),saves,this,portraitWorker);
        engine.faceWanted=prefs.getBoolean("face_priority",true);
        autoWanted=prefs.getBoolean(PREF_AUTO_TRACK,false);
        proPanel=new ProPanel(this,engine,normalShelf,this::ringTargetChanged);
        root.rail=proPanel;shelf.addView(proPanel.editor,new FrameLayout.LayoutParams(-1,-1));
        root.mount();setContentView(root);arrange(orientation);
        grip=new Grip(this,this::turnRing);
        power=getSystemService(PowerManager.class);
        rotation=new OrientationEventListener(this,android.hardware.SensorManager.SENSOR_DELAY_NORMAL){
            public void onOrientationChanged(int value){if(value<0)return;int nearest=((value+45)/90*90)%360;
                int diff=Math.abs(((value-nearest+540)%360)-180);
                if(diff<=32 && orientation!=nearest){orientation=nearest;arrange(nearest);}}
        };
        stage.surface.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder h){engine.surface(true);}
            public void surfaceChanged(SurfaceHolder h,int f,int w,int ht){engine.surface(true);}
            public void surfaceDestroyed(SurfaceHolder h){engine.surface(false);}
        });
        stage.touch.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN && engine.canFocus()){
                if(lookStrip.open()){closeLooks();return true;}
                proPanel.collapse();
                float x=e.getX(),y=e.getY();long now=e.getEventTime();
                boolean twice=(engine.faceWanted || autoWanted) && lastTap>0 && now-lastTap<ViewConfiguration.getDoubleTapTimeout()
                        && Math.hypot(x-tapX,y-tapY)<ViewConfiguration.get(this).getScaledDoubleTapSlop();
                lastTap=twice?0:now;tapX=x;tapY=y;
                if(twice)trackSubject(x,y,stage.live==null?stage.surface:stage.live);else aimFocus(x,y,false);
            }
            return true;
        });
        openIntentHandled=state!=null && state.getBoolean("open_handled");
        if(openIntentHandled || !receiveLook(getIntent()))restoreLook();
        if(!permitted())requestPermissions(new String[]{Manifest.permission.CAMERA},10);
        changed();
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);openIntentHandled=false;receiveLook(intent);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putBoolean("open_handled",openIntentHandled);
    }
    private boolean receiveLook(Intent intent){
        if(intent==null || !(Intent.ACTION_VIEW.equals(intent.getAction()) || Intent.ACTION_SEND.equals(intent.getAction())))return false;
        Uri attachment;
        try{attachment=LookImport.attachment(intent);}catch(RuntimeException e){attachment=null;}
        if(attachment==null){
            openIntentHandled=true;flash("请选择要打开的 .xmp 或 .cube 文件");return false;
        }
        if(idle){idle=false;syncCamera();}
        if(lookStrip.open())closeLooks();
        armIdle();loadLook(null,attachment,true);return true;
    }
    private void restoreLook(){
        String selected=prefs.getString("lut","");
        if(selected.isEmpty())return;
        if(new File(new File(getFilesDir(),"looks"),selected).isFile())loadLook(selected,null,false);
        else prefs.edit().remove("lut").apply();
    }
    private boolean permitted(){return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;}
    private void initCatalog(){
        if(catalog!=null||!permitted())return;
        try{
            catalog=new CameraCatalog(engine.manager);
            int lastMm=prefs.getInt("last_focal_mm",catalog.millimeters(1));
            float remembered=catalog.focalStops.getOrDefault(lastMm,1f);
            zoom=nearestPreset(remembered);
            CameraCatalog.Lens l=catalog.choose(zoom,raw);
            if(l==null){raw=false;zoom=nearestPreset(remembered);l=catalog.choose(zoom,false);if(l==null){zoom=1;l=catalog.main;}}
            engine.select(l,zoom,raw,savedSize(l),savedRaw(l));stage.format(l,engine.jpegSize,ASPECTS[ratio]);buildPresets();
            if(Build.VERSION.SDK_INT>=31){
                List<CameraCatalog.Lens> cameras=new ArrayList<>(catalog.all);
                portraitWorker.execute(()->{
                    try{portraitOptions=PortraitMode.discover(engine.manager,cameras);}
                    catch(RuntimeException ignored){/* Retry transient vendor errors on the first tap. */}
                });
            }
        }catch(Exception e){error=CameraEngine.reason(e);}
    }
    @Override protected void onResume(){super.onResume();resumed=true;idle=false;autoFailed=false;thermal=power.getCurrentThermalStatus();
        startBattery=batteryTemperature();foregroundStart=SystemClock.elapsedRealtime();
        applyPreviewPolicy();
        power.addThermalStatusListener(getMainExecutor(),heatListener);
        initCatalog();syncCamera();armIdle();changed();exportError();refreshThumbnail(null);}
    @Override protected void onPause(){resumed=false;lastTap=0;portraitTappedAt=0;stopAutomatic();engine.stopSubject();portraitProbe++;probingPortrait=false;lookStrip.hide();proPanel.collapse();ringTargetChanged();endTrial("离开相机");main.removeCallbacks(park);power.removeThermalStatusListener(heatListener);
        syncCamera();super.onPause();}
    @Override protected void onDestroy(){dead=true;stopAutomatic();portraitWorker.shutdownNow();lookStrip.close();stage.histogram.close();if(saves.observer==this)saves.observer=null;main.removeCallbacksAndMessages(null);writer.shutdown();super.onDestroy();}
    @Override public void onRequestPermissionsResult(int req,String[] p,int[] result){
        super.onRequestPermissionsResult(req,p,result);
        if(req==10){initCatalog();syncCamera();changed();}
    }
    private void armIdle(){main.removeCallbacks(park);if(resumed&&trialStart==0)main.postDelayed(park,IDLE_MS);}
    private void applyPreviewPolicy(){
        int goal=60;
        if(lowFps)goal=15;
        else if(thermal>=PowerManager.THERMAL_STATUS_MODERATE)goal=30;
        engine.previewPolicy(goal);
    }
    private void updatePreviewRate(){
        boolean active=resumed && !idle && !tooHot() && engine.ready();
        int limit=engine.frameLimit();
        stage.rateHint.set(active && stage.live==null && engine.portrait==null?limit:0);
        if(stage.live!=null){
            boolean sensorPaced=engine.portrait==null && engine.fpsMax()>0 && engine.fpsMax()<=limit;
            stage.live.frameLimit(active?limit:0,sensorPaced);
        }
    }
    private boolean tooHot(){return thermal>=PowerManager.THERMAL_STATUS_SEVERE;}
    private boolean texturePortrait(){return engine.portrait!=null && Build.VERSION.SDK_INT<34;}
    private boolean gradedPreview(){
        return table!=null && !portraitNative && (liveWanted || lookStrip.open() && !stripNative);
    }
    private void syncCamera(){
        boolean on=resumed&&permitted()&&catalog!=null&&!idle&&!tooHot();
        Cube grade=gradedPreview()?table:null;
        boolean browse=lookStrip.open() && !stripNative;
        boolean live=on && !portraitNative && (grade!=null || engine.portrait!=null || browse && stage.live!=null);
        Size source=live?(engine.portrait==null?engine.lens.liveSize():engine.portrait.preview):null;
        if(stage.live!=null && (!live || stage.live.lens!=engine.lens || !stage.live.sourceSize.equals(source)))detachLive();
        if(live && stage.live==null) {
            engine.waitForPreview();
            if(engine.portrait==null && !engine.lens.texturePreview || getSystemService(android.app.ActivityManager.class)
                    .getDeviceConfigurationInfo().reqGlEsVersion<0x30000){
                liveRejected("镜头或设备未提供所需的纹理输出");return;
            }
            LivePreview view=new LivePreview(this,engine.lens,stage.swapped,grade,source,new LivePreview.Listener(){
                public void inputReady(LivePreview sender,Surface input){
                    if(stage.live!=sender)return;
                    liveReady=true;engine.liveInput(input);syncCamera();changed();
                }
                public void failed(LivePreview sender,String reason){if(stage.live==sender)liveRejected(reason);}
            });
            stage.live=view;
            stage.frame.addView(view,1,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
            stage.requestLayout();
        } else if(live){stage.live.select(grade);}
        if(!on){pendingHalf=false;halfKeyDown=false;}
        if(!on || !live || liveReady)engine.enabled(on);
        grip.enable(on && (ring!=Ring.OFF || proPanel.editing() || engine.portrait!=null && engine.portrait.adjustable));
        updatePreviewRate();updateAids();
        if(on && rotation.canDetectOrientation())rotation.enable();else rotation.disable();
    }
    private void detachLive(){
        LivePreview old=stage.live;
        if(old==null)return;
        engine.waitForPreview();engine.liveInput(null);
        stage.live=null;liveReady=false;old.stop();stage.frame.removeView(old);
    }
    @Override public void retryLiveSize(){detachLive();syncCamera();}
    @Override public void portraitError(String reason){
        if(engine.portrait==null)return;
        pendingPortrait=false;main.removeCallbacks(portraitTimeout);
        if(!texturePortrait() && stage.live!=null && !portraitNative && !engine.busy()){
            portraitNative=true;syncCamera();changed();flash("人像已切回系统取景，LUT 用于成片");return;
        }
        leavePortrait();flash("系统人像未能继续："+reason);
    }
    @Override public void liveRejected(String reason){
        if(engine.portrait!=null){
            pendingPortrait=false;main.removeCallbacks(portraitTimeout);
            if(texturePortrait()){leavePortrait();flash("系统人像取景不可用："+reason);return;}
            portraitNative=true;syncCamera();changed();flash("使用系统人像取景，LUT 用于成片");return;
        }
        stripNative=true;
        liveWanted=false;prefs.edit().putBoolean("live_preview",false).apply();
        syncCamera();changed();
        flash("已恢复原生取景 · "+reason);
    }
    @Override public void onUserInteraction(){super.onUserInteraction();armIdle();}

    private void makePage(){
        getWindow().setDecorFitsSystemWindows(false);
        root=new CameraDesk(this);root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets bars=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return in;});
        head=strip(PAPER);head.setPadding(dp(12),0,dp(9),0);root.header=head;
        brand=new ImageView(this);brand.setImageResource(R.drawable.chroma_header);
        brand.setContentDescription(getString(R.string.app_name));brand.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brand.setPadding(dp(4),dp(4),dp(4),dp(4));head.addView(brand);
        frameButton=headerIcon("白框水印",()->{
            setWhiteFrame(!whiteFrame);
            flash(whiteFrame?"已开启白框水印 · 仅 JPEG":"已关闭白框水印");
        });
        syncWhiteFrame(prefs.getBoolean(PrintFrame.PREF,false));
        headerFormats=strip(PAPER);headerFormats.setGravity(Gravity.CENTER);
        weight(head,headerFormats);
        ratioButton=button(head,"画幅",this::ratioMenu);ratioButton.setGravity(Gravity.CENTER);
        ratioButton.setTypeface(getResources().getFont(R.font.lens_scale));ratioButton.setTextSize(13);
        ratioButton.setIncludeFontPadding(false);ratioButton.setPadding(0,0,0,0);
        ratioButton.setBackground(CameraStyle.frameRatio(ratioButton));
        settingsButton=headerIcon("设置",this::settingsMenu);
        settingsButton.setImageDrawable(glyph(CameraGlyph.Symbol.SETTINGS,25,TEXT));
        pixelButton=button(headerFormats,"—",this::pixelMenu);pixelButton.setContentDescription("保存像素");
        formatButton=button(headerFormats,"JPEG",this::formatMenu);
        for(Button button:new Button[]{pixelButton,formatButton}){
            button.setTypeface(getResources().getFont(R.font.lens_scale));
            button.setTextSize(14);button.setPadding(dp(5),0,dp(5),0);
            button.setLetterSpacing(.04f);
        }
        pixelButton.setTextColor(MUTE);formatButton.setIncludeFontPadding(false);
        stage=new CameraStage(this);root.stage=stage;
        lookStrip=new LookStrip(this,lookLibrary,this::selectLook,this::openLibrary,this::closeLooks);
        stage.hud.addView(lookStrip,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        cover=new Button(this);styleButton(cover,PANEL,TEXT);cover.setBackground(CameraStyle.ripple(CameraStyle.finish(this,10,0xff47484a,PANEL,0xff121315)));cover.setSingleLine(false);cover.setMaxWidth(dp(270));
        stage.addView(cover,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        cover.setOnClickListener(v->{
            if(!permitted()){
                if(shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))requestPermissions(new String[]{Manifest.permission.CAMERA},10);
                else startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
            }else if(!tooHot()){
                idle=false;error="";initCatalog();syncCamera();if(engine.blocked())engine.retry();armIdle();changed();
            }
        });
        FrameLayout status=new FrameLayout(this);status.setBackgroundColor(PAPER);root.status=status;
        modeTabs=strip(PAPER);modeTabs.setGravity(Gravity.CENTER);
        status.addView(modeTabs,new FrameLayout.LayoutParams(-1,-1));
        lookButton=button(modeTabs,"滤镜",this::lookMenu);
        lookButton.setTextSize(11);lookButton.setIncludeFontPadding(false);
        lookButton.setPadding(0,0,0,0);lookButton.setGravity(Gravity.CENTER);
        CameraStyle.above(lookButton,CameraGlyph.Symbol.LUT,24,1,TEXT);
        startGap=new Space(this);modeTabs.addView(startGap);
        simpleToggle=button(modeTabs,"简洁",()->setProfessional(false));
        proToggle=button(modeTabs,"专业",()->setProfessional(true));
        for(Button tab:new Button[]{simpleToggle,proToggle}){
            tab.setTextSize(15);tab.setGravity(Gravity.CENTER);
            tab.setLayoutParams(new LinearLayout.LayoutParams(dp(62),-1));
        }
        endGap=new Space(this);modeTabs.addView(endGap);
        apertureIcon=new ApertureIcon(this);apertureButton=new ImageButton(this);
        apertureButton.setImageDrawable(apertureIcon);apertureButton.setBackground(CameraStyle.quiet(apertureButton,true));
        apertureButton.setScaleType(ImageView.ScaleType.CENTER);apertureButton.setPadding(0,0,0,0);
        apertureButton.setContentDescription("虚拟光圈");apertureButton.setOnClickListener(v->togglePortrait());
        modeTabs.addView(apertureButton,new LinearLayout.LayoutParams(dp(48),-1));
        banner=text("",12,TEXT);banner.setBackgroundColor(PAPER);banner.setPadding(dp(12),0,dp(7),0);
        banner.setMaxLines(3);banner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        banner.setVisibility(View.GONE);root.notice=banner;
        banner.setOnClickListener(v->{main.removeCallbacks(hideBanner);v.setVisibility(View.GONE);});

        shelf=new FrameLayout(this);shelf.setBackgroundColor(PAPER);root.shelf=shelf;
        normalShelf=strip(PAPER);normalShelf.setGravity(Gravity.CENTER);normalShelf.setPadding(dp(4),0,dp(4),0);
        shelf.addView(normalShelf,new FrameLayout.LayoutParams(-1,-1));
        barrel=strip(0);barrel.setGravity(Gravity.CENTER_VERTICAL);
        normalShelf.addView(barrel,new LinearLayout.LayoutParams(0,dp(56),1));
        lenses=new LinearLayout(this);lenses.setGravity(Gravity.CENTER);barrel.addView(lenses,new LinearLayout.LayoutParams(-1,-1));
        portraitShelf=strip(PANEL);portraitShelf.setGravity(Gravity.CENTER);portraitShelf.setVisibility(View.GONE);
        shelf.addView(portraitShelf,new FrameLayout.LayoutParams(-1,-1));
        apertureLabel=text("",13,TEXT);apertureLabel.setGravity(Gravity.CENTER);apertureLabel.setMaxLines(2);
        portraitShelf.addView(apertureLabel);
        apertureRuler=new ParameterRuler(this,new ParameterRuler.Listener(){
            public void point(ParameterRuler.Stop stop){drawStrength((int)stop.value);}
            public void apply(ParameterRuler.Stop stop,boolean released){applyStrength((int)stop.value,released);}
            public void sync(){if(engine!=null && engine.portrait!=null)apertureRuler.syncValue(engine.portrait.strength);}
        });
        apertureRuler.setContentDescription("人像虚化强度");portraitShelf.addView(apertureRuler);
        automaticPortrait=text("系统自动虚化",14,MUTE);automaticPortrait.setGravity(Gravity.CENTER);portraitShelf.addView(automaticPortrait);
        lookButton.setOnLongClickListener(v->{openLibrary();return true;});
        dock=new FrameLayout(this);dock.setBackgroundColor(PAPER);root.dock=dock;
        lastButton=new ImageButton(this);lastButton.setContentDescription("画册");
        lastButton.setBackground(CameraStyle.finish(this,7,0xff3b3c40,0xff191a1d,0xff131416));
        lastButton.setForeground(CameraStyle.quiet(lastButton,true));lastButton.setClipToOutline(true);
        lastButton.setPadding(0,0,0,0);setThumbnail(null);
        lastButton.setOnClickListener(v->startActivity(new Intent(this,PhotoBookActivity.class)));dock.addView(lastButton);
        shutter=new Shutter();shutter.setContentDescription("拍照");shutter.setOnClickListener(v->shoot(shutter.pressTime()));
        dock.addView(shutter,new FrameLayout.LayoutParams(dp(86),dp(86),Gravity.CENTER));
        hint=text("取景",11,TEXT);hint.setGravity(Gravity.CENTER);hint.setSingleLine();hint.setIncludeFontPadding(false);
        hint.setBackground(CameraStyle.quiet(hint,true));hint.setPadding(0,0,0,0);
        hint.setTypeface(getResources().getFont(R.font.lens_scale));hint.setLetterSpacing(.035f);
        meter=new CameraStyle.Meter(this);hint.setCompoundDrawables(null,meter,null,null);
        hint.setCompoundDrawablePadding(dp(3));
        hint.setContentDescription("查看取景与温度");hint.setOnClickListener(v->heatMenu());hint.setFocusable(true);
        dock.addView(hint);
    }
    private ImageButton headerIcon(String description,Runnable action){
        ImageButton icon=new ImageButton(this);icon.setBackground(CameraStyle.quiet(icon,true));
        icon.setContentDescription(description);icon.setScaleType(ImageView.ScaleType.CENTER);icon.setPadding(0,0,0,0);
        icon.setOnClickListener(v->action.run());head.addView(icon);return icon;
    }
    private void setWhiteFrame(boolean enabled){
        syncWhiteFrame(enabled);prefs.edit().putBoolean(PrintFrame.PREF,enabled).apply();
    }
    private void syncWhiteFrame(boolean enabled){
        whiteFrame=enabled;frameButton.setSelected(enabled);frameButton.setStateDescription(enabled?"开启":"关闭");
        frameButton.setImageDrawable(glyph(CameraGlyph.Symbol.PRINT,24,enabled?CameraStyle.INDEX:TEXT));
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void setThumbnail(Bitmap photo){
        if(photo==null){
            lastButton.setScaleType(ImageView.ScaleType.CENTER);
            lastButton.setImageDrawable(glyph(CameraGlyph.Symbol.FILM,23,TEXT));
        }else{
            lastButton.setScaleType(ImageView.ScaleType.CENTER_CROP);lastButton.setImageBitmap(photo);
        }
    }
    private void refreshThumbnail(Uri saved){
        int generation=++thumbnailGeneration;
        Uri cached=thumbnailUri;int size=dp(48);
        writer.execute(()->{
            Uri uri=saved;
            try{
                if(uri==null){
                    Uri photos=android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                    try(android.database.Cursor c=PhotoStore.pictures(getContentResolver())){
                        if(c!=null && c.moveToFirst())uri=ContentUris.withAppendedId(photos,c.getLong(0));
                    }
                }
                if(Objects.equals(uri,cached))return;
                Bitmap photo=uri==null?null:getContentResolver().loadThumbnail(uri,new Size(size,size),null);
                Uri latest=uri;main.post(()->{
                    if(!dead && generation==thumbnailGeneration){thumbnailUri=latest;setThumbnail(photo);}
                });
            }catch(IOException|RuntimeException ignored){/* Keep the album accessible when a thumbnail is unavailable. */}
        });
    }
    private CameraGlyph glyph(CameraGlyph.Symbol icon,int size,int color){return new CameraGlyph(this,icon,size,color);}
    private LinearLayout strip(int color){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);v.setBackgroundColor(color);return v;}
    private void weight(LinearLayout p,View v){p.addView(v,new LinearLayout.LayoutParams(0,-1,1));}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setTypeface(getResources().getFont(R.font.interface_text));t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setGravity(Gravity.CENTER_VERTICAL);return t;}
    private void styleButton(Button b,int bg,int fg){
        b.setTypeface(getResources().getFont(R.font.interface_text));b.setLetterSpacing(.018f);
        b.setTextColor(fg);b.setTextSize(14);b.setAllCaps(false);b.setSingleLine(true);b.setEllipsize(TextUtils.TruncateAt.END);
        b.setFontFeatureSettings("tnum");b.setPadding(dp(10),0,dp(10),0);b.setMinWidth(dp(44));b.setMinimumWidth(dp(44));
        b.setMinHeight(0);b.setMinimumHeight(0);b.setStateListAnimator(null);
        b.setBackground(bg==0?CameraStyle.quiet(b,true):CameraStyle.ripple(new ColorDrawable(bg)));
    }
    private Button button(LinearLayout p,String s,Runnable action){
        Button b=new Button(this);styleButton(b,0,TEXT);b.setText(s);b.setOnClickListener(v->action.run());
        p.addView(b,new LinearLayout.LayoutParams(-2,-1));return b;
    }
    private void arrange(int degrees){
        boolean side=degrees%180!=0;
        root.attitude(degrees);stage.attitude(degrees);lookStrip.attitude(degrees);
        if(automatic!=null)automatic.policy(degrees,lowFps||thermal>=PowerManager.THERMAL_STATUS_MODERATE);
        DialogDesk openDialog=dialogDesk.get();if(openDialog!=null)openDialog.attitude(degrees);
        WindowInsetsController bars=getWindow().getInsetsController();
        if(bars!=null){
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsets.Type.statusBars());
            if(side)bars.hide(WindowInsets.Type.navigationBars());else bars.show(WindowInsets.Type.navigationBars());
        }
        proPanel.arrangement(side);
        int direction=side?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL;
        head.setOrientation(direction);headerFormats.setOrientation(direction);modeTabs.setOrientation(direction);
        head.setPadding(dp(side?0:9),dp(side?8:0),dp(side?0:9),dp(side?8:0));
        head.setGravity(Gravity.CENTER);
        for(View button:new View[]{brand,frameButton,ratioButton,settingsButton}){
            int edge=dp(button==ratioButton?50:44);
            button.setLayoutParams(side?new LinearLayout.LayoutParams(-1,edge):new LinearLayout.LayoutParams(edge,button==brand?edge:-1));
        }
        headerFormats.setLayoutParams(side?new LinearLayout.LayoutParams(-1,0,1):new LinearLayout.LayoutParams(0,-1,1));
        formatButton.setSingleLine(!side);formatButton.setMaxLines(side?2:1);
        for(Button button:new Button[]{pixelButton,formatButton}){
            button.setPadding(dp(2),0,dp(2),0);
            button.setAutoSizeTextTypeUniformWithConfiguration(9,side?12:14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            button.setHorizontallyScrolling(false);button.setGravity(Gravity.CENTER);
            button.setLayoutParams(side?new LinearLayout.LayoutParams(-1,dp(44)):
                    new LinearLayout.LayoutParams(0,-1,button==pixelButton?.42f:.58f));
        }
        modeTabs.setPadding(dp(side?0:20),0,dp(side?0:20),0);
        for(View gap:new View[]{startGap,endGap})
            gap.setLayoutParams(side?new LinearLayout.LayoutParams(-1,0,1):new LinearLayout.LayoutParams(0,-1,1));
        for(Button tab:new Button[]{simpleToggle,proToggle}){
            tab.setIncludeFontPadding(false);
            tab.setLayoutParams(side?new LinearLayout.LayoutParams(-1,dp(54)):new LinearLayout.LayoutParams(dp(70),dp(42)));
        }
        for(View icon:new View[]{lookButton,apertureButton})
            icon.setLayoutParams(side?new LinearLayout.LayoutParams(-1,dp(52)):new LinearLayout.LayoutParams(dp(54),-1));
        portraitShelf.setOrientation(direction);apertureRuler.vertical(side);
        apertureLabel.setLayoutParams(side?new LinearLayout.LayoutParams(-1,dp(50)):new LinearLayout.LayoutParams(dp(72),-1));
        for(View v:new View[]{automaticPortrait,apertureRuler})v.setLayoutParams(side?new LinearLayout.LayoutParams(-1,0,1):new LinearLayout.LayoutParams(0,-1,1));
        banner.setGravity(Gravity.CENTER);banner.setPadding(dp(3),0,dp(3),0);
        banner.setMaxLines(side?2:3);banner.setTextSize(side?11:12);
        normalShelf.setOrientation(direction);barrel.setOrientation(direction);
        normalShelf.setPadding(dp(side?0:10),0,dp(side?0:10),0);
        barrel.setLayoutParams(side?new LinearLayout.LayoutParams(-1,0,1):new LinearLayout.LayoutParams(0,dp(56),1));
        lenses.setOrientation(direction);sizeFocalButtons();
        dockPosition(lastButton,degrees,true);dockPosition(hint,degrees,false);
    }
    private void dockPosition(View v,int degrees,boolean album){
        boolean side=degrees%180!=0;
        int gravity=side?Gravity.CENTER_HORIZONTAL|((degrees==90)==album?Gravity.TOP:Gravity.BOTTOM):
                Gravity.CENTER_VERTICAL|(album?Gravity.LEFT:Gravity.RIGHT);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(album?48:62),dp(48),gravity);
        if(side){p.topMargin=dp(30);p.bottomMargin=dp(30);}
        else{p.leftMargin=dp(23);p.rightMargin=dp(16);}
        v.setLayoutParams(p);
    }
    private void setProfessional(boolean visible){
        if(engine.portrait!=null){if(engine.busy())return;leavePortrait();}
        showProfessional=visible;prefs.edit().putBoolean("pro_sidebar",visible).apply();updateAids();
    }
    private final class Shutter extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Shader rim,face;
        private final float density=getResources().getDisplayMetrics().density;
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            rim=new SweepGradient(w*.5f,h*.5f,new int[]{0xff88898b,0xfffaf8f3,0xff9a9996,0xff525558,
                0xffd0cec9,0xfffffdf6,0xff78797b,0xff46474a,0xff88898b},null);
            face=new RadialGradient(w*.42f,h*.31f,h*.64f,new int[]{0xffffffff,0xfff9f9f7,0xffe3e3e0},null,Shader.TileMode.CLAMP);
        }
        private long touchTime=-1;
        Shutter(){super(CameraActivity.this);setFocusable(true);setClickable(true);}
        long pressTime(){return touchTime>=0?touchTime:SystemClock.uptimeMillis();}
        @Override public boolean onTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(isEnabled()){
                        setPressed(true);touchTime=e.getEventTime();
                        try{performClick();}finally{touchTime=-1;}
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:setPressed(false);break;
            }
            return true;
        }
        protected void onDraw(Canvas c){
            float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(x,y)-dp(2);
            paint.setStyle(Paint.Style.FILL);paint.setShader(rim);
            c.drawCircle(x,y,r,paint);
            paint.setShader(null);paint.setColor(0xff101113);
            c.drawCircle(x,y,r-1.1f*density,paint);
            c.save();
            for(int i=0;i<60;i++){
                paint.setColor(i==0?CameraStyle.INDEX:i%5==0?0xffe0e0de:0xff77787b);
                paint.setStrokeWidth((i==0?2:.8f)*density);
                c.drawLine(x,y-r+2.4f*density,x,y-r+(i%5==0?5.6f:4.1f)*density,paint);
                c.rotate(6,x,y);
            }
            c.restore();
            float cap=r-(isPressed()?10:7.7f)*density;
            paint.setColor(0xff93938f);c.drawCircle(x,y+density*.7f,cap,paint);
            paint.setShader(face);c.drawCircle(x,y,cap,paint);paint.setShader(null);
            if(isPressed()||isFocused()){
                paint.setStyle(Paint.Style.STROKE);paint.setColor(CameraStyle.INDEX);
                paint.setStrokeWidth(1.4f*density);c.drawCircle(x,y,r-3.7f*density,paint);
            }
        }
        @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
    }
    private void label(TextView view,String text){if(!TextUtils.equals(view.getText(),text))view.setText(text);}
    private void enable(View v,boolean on){v.setEnabled(on);v.setAlpha(on?1f:.48f);}
    private float nearestPreset(float current){
        float chosen=current;double distance=Double.POSITIVE_INFINITY;
        for(Map.Entry<Integer,Float> entry:catalog.focalStops.entrySet()){
            float stop=entry.getValue();
            if(!showStop(entry.getKey()) || catalog.choose(stop,raw)==null)continue;
            double gap=Math.abs(Math.log(stop/current));
            if(gap<distance){distance=gap;chosen=stop;}
        }
        return chosen;
    }
    private void rebuildSelectedPresets(){
        buildPresets();if(engine.portrait==null)changeZoom(nearestPreset(zoom));changed();
    }
    private void buildPresets(){
        highlightedLens=-1;lenses.removeAllViews();moreStops=null;if(catalog==null)return;
        ArrayList<Integer> stops=new ArrayList<>();
        for(int mm:catalog.focalStops.keySet())if(showStop(mm))stops.add(mm);
        if(stops.isEmpty()){selectedStops=null;prefs.edit().remove("focal_stops").apply();stops.addAll(catalog.defaultStops);}
        int count=stops.size()>5?4:stops.size();
        for(int i=0;i<count;i++){
            int mm=stops.get(i);float z=catalog.focalStops.get(mm);
            Button b=focalButton(String.valueOf(mm));b.setContentDescription(mm+" mm");b.setTag(z);
            b.setOnClickListener(v->changeZoom(z));lenses.addView(b);
        }
        if(count<stops.size()){
            moreStops=focalButton("···");moreStops.setContentDescription("更多常用焦段");
            moreStops.setOnClickListener(v->{
                String[] labels=new String[stops.size()];
                for(int i=0;i<labels.length;i++)labels[i]=stops.get(i)+" mm";
                dialogBuilder().setTitle("焦段").setSingleChoiceItems(labels,stops.indexOf(catalog.millimeters(zoom)),(dlg,i)->{
                    float z=catalog.focalStops.get(stops.get(i));dlg.dismiss();changeZoom(z);
                }).setNegativeButton("关闭",null).show();
            });lenses.addView(moreStops);
        }
        sizeFocalButtons();
    }
    private Button focalButton(String value){
        Button b=new Button(this);styleButton(b,0,TEXT);
        b.setText(value);b.setSingleLine();b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(0);b.setMinimumHeight(0);
        b.setPadding(dp(1),0,dp(1),0);b.setGravity(Gravity.CENTER);b.setTypeface(getResources().getFont(R.font.lens_scale));
        b.setIncludeFontPadding(false);
        b.setAutoSizeTextTypeUniformWithConfiguration(10,21,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        return b;
    }
    private void sizeFocalButtons(){
        boolean side=lenses.getOrientation()==LinearLayout.VERTICAL;
        for(int i=0;i<lenses.getChildCount();i++){
            Button stop=(Button)lenses.getChildAt(i);
            stop.setLayoutParams(side?new LinearLayout.LayoutParams(-1,0,1):new LinearLayout.LayoutParams(0,-1,1));
            stop.setBackground(CameraStyle.ripple(new CameraStyle.Engraving(this,side)));
            stop.setPadding(dp(side?14:2),dp(side?0:13),dp(2),0);
        }
    }
    private void markFocal(Button stop,int mm,boolean selected){
        stop.setSelected(selected);
        stop.setTextColor(selected?CameraStyle.INDEX:0xffe2e2df);
        String value=Integer.toString(mm);
        if(!selected){label(stop,value);return;}
        android.text.SpannableString number=new android.text.SpannableString(value+" mm");
        number.setSpan(new android.text.style.RelativeSizeSpan(.62f),value.length(),number.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        stop.setText(number);
    }
    private boolean showStop(int mm){return selectedStops==null?catalog.defaultStops.contains(mm):selectedStops.contains(String.valueOf(mm));}
    private LivePreview watchedPortrait;
    private long portraitReadyAt,portraitTappedAt,portraitSetupAt;
    private String portraitTiming="";
    private final Runnable portraitTimeout=()->{
        if(resumed && engine.portrait!=null && !idle && !tooHot() && !engine.ready())
            portraitError("系统人像启动超时");
    };
    private boolean pendingPortrait;
    private final Runnable checkPortraitFrames=new Runnable(){
        @Override public void run(){
            if(watchedPortrait==null || watchedPortrait!=stage.live || !engine.ready() || !resumed)return;
            long since=Math.max(portraitReadyAt,watchedPortrait.lastFrameAt);
            if(engine.busy())portraitReadyAt=SystemClock.elapsedRealtime();
            else if(SystemClock.elapsedRealtime()-since>=3200){
                portraitError("虚化取景未收到新画面");return;
            }
            main.postDelayed(this,1000);
        }
    };
    private void stopAutomatic(){
        if(automatic!=null){AutoTracker previous=automatic;automatic=null;previous.close();}
    }
    private void syncAutomatic(){
        if(!autoWanted || autoFailed || dead || !resumed || idle || tooHot() || !hasWindowFocus()
                || !engine.ready() || lookStrip.open() || !engine.autoSupported()){
            stopAutomatic();return;
        }
        if(automatic==null)automatic=new AutoTracker(stage,engine,()->{
            autoFailed=true;stopAutomatic();flash("当前取景无法识别主体，可轻点对焦");
        });
        automatic.policy(orientation,lowFps||thermal>=PowerManager.THERMAL_STATUS_MODERATE);
    }
    private void updateAids(){
        boolean active=resumed&&engine.ready()&&!idle&&!tooHot();
        boolean waiting=resumed && !idle && !tooHot() && engine.portrait!=null && !active;
        if(waiting!=pendingPortrait){
            pendingPortrait=waiting;
            main.removeCallbacks(portraitTimeout);
            if(waiting)main.postDelayed(portraitTimeout,7500);
        }
        LivePreview watch=active && engine.portrait!=null?stage.live:null;
        if(watchedPortrait!=watch){
            main.removeCallbacks(checkPortraitFrames);
            watchedPortrait=watch;portraitReadyAt=SystemClock.elapsedRealtime();
            if(watch!=null){
                main.postDelayed(checkPortraitFrames,3300);
                if(portraitTappedAt>0)watch.measureNextFrame(portraitReadyAt,stamp->{
                    if(watchedPortrait!=watch || portraitTappedAt==0 || !resumed)return;
                    portraitTiming="点按到虚化首帧  "+(stamp-portraitTappedAt)+" ms"
                            +"\n准备 "+(portraitSetupAt-portraitTappedAt)+" ms · 连接 "+(portraitReadyAt-portraitSetupAt)
                            +" ms · 等待画面 "+(stamp-portraitReadyAt)+" ms";
                    portraitTappedAt=0;
                });
            }
        }
        boolean economical=lowFps||thermal>=PowerManager.THERMAL_STATUS_MODERATE;
        stage.aids(grid,histogram,active,economical);
        syncAutomatic();
        lookStrip.source(active?(stage.live==null?stage.surface:stage.live):null,economical);
        proPanel.show(showProfessional && engine.portrait==null,active);
        boolean normal=engine.portrait==null;
        if(proToggle.isSelected()!=(normal && showProfessional) || simpleToggle.isSelected()!=(normal && !showProfessional) || proToggle.getContentDescription()==null){
            modeTab(proToggle,normal && showProfessional,"专业");modeTab(simpleToggle,normal && !showProfessional,"简洁");
        }
        engine.meterVisible(normal && active && (engine.reading==null || engine.lens.logical || engine.lens.explicitFocal() || opticsDialog!=null || showProfessional&&!engine.pro.fixed()));
    }
    private void modeTab(Button tab,boolean selected,String name){
        CameraStyle.tab(tab,selected);tab.setLetterSpacing(.09f);
        tab.setContentDescription(name+"布局");
        tab.setPadding(0,0,0,0);
    }
    @Override public void changed(){
        if(dead||engine==null)return;
        updatePreviewRate();
        if(resyncAfterCapture && !engine.busy()){
            resyncAfterCapture=false;syncCamera();
        }
        boolean busy=engine.busy(),active=engine.ready();
        if(trialStart!=0 && (tooHot() || !active || busy || trialTable!=table || trialLive!=liveReady
                || trialZoom!=zoom || trialRaw!=raw || trialRatio!=ratio || trialLow!=lowFps))
            endTrial(tooHot()?"系统温控暂停":"取景条件变化");
        ratioButton.setContentDescription("画幅 "+RATIOS[ratio]);label(ratioButton,RATIOS[ratio]);label(formatButton,engine.rawWanted?"JPG+DNG":"JPEG");
        String pixels=engine.jpegSize==null?"—":frameMegapixels(engine.jpegSize).replace(" MP","M");
        label(pixelButton,pixels);pixelButton.setStateDescription(pixels);enable(pixelButton,!busy&&engine.lens!=null&&engine.portrait==null);
        enable(settingsButton,!busy && engine.portrait==null);enable(ratioButton,!busy);enable(formatButton,!busy&&catalog!=null&&engine.portrait==null);
        enable(apertureButton,!busy&&!probingPortrait&&catalog!=null&&!loading);
        boolean irisOpen=probingPortrait || engine.portrait!=null;
        apertureButton.setSelected(irisOpen);
        if(!apertureRuler.held())apertureIcon.state(irisOpen,engine.portrait!=null && engine.portrait.adjustable?engine.portrait.strength:-1,true);
        apertureButton.setStateDescription(engine.portrait==null?(probingPortrait?"检查中":"关闭"):!active?"等待人像取景":engine.portrait.adjustable?"虚化强度 "+engine.portrait.strength:"自动虚化");
        String lookLabel=table==null?"滤镜":lookButton.getPaint().measureText(lutName)<=dp(44)?lutName:table.preset==null?"CUBE":"XMP";
        apertureRuler.setEnabled(active&&!busy);
        label(lookButton,loading?"读取中":lookLabel);
        lookButton.setContentDescription("LUT · "+(table==null?"原色":lutName));
        if(lookButton.isSelected()!=(table!=null)){
            lookButton.setSelected(table!=null);
            int ink=table==null?TEXT:CameraStyle.INDEX;lookButton.setTextColor(ink);
            CameraStyle.above(lookButton,CameraGlyph.Symbol.LUT,24,1,ink);
        }
        enable(lookButton,!busy&&!loading);enable(lastButton,!busy);
        lookStrip.status(lutId,loading,busy,engine.portrait!=null && portraitNative || stripNative,
                engine.rawWanted && table!=null && table.preset!=null);
        enable(shutter,active&&!busy&&!loading&&engine.room(engine.rawWanted));
        shutter.invalidate();
        for(int i=0;i<lenses.getChildCount();i++){
            View b=lenses.getChildAt(i);enable(b,!busy && (b==moreStops || catalog.choose((Float)b.getTag(),raw)!=null));
        }
        updateAids();
        updateZoomDisplay();
        String caption=!permitted()?"允许使用相机":tooHot()?"温度较高，取景已暂停":idle?"轻点恢复取景":
                engine.blocked()||catalog==null&&!error.isEmpty()?error+" · 重试":!active?(engine.portrait!=null?"正在开启虚化…":"正在连接相机…"):"";
        label(cover,caption);cover.setVisibility(caption.isEmpty()?View.GONE:View.VISIBLE);
        applyPendingHalf();
    }
    private void updateZoomDisplay(){
        if(catalog!=null){
            int selected=-1,mm=catalog.millimeters(zoom);
            for(int i=0;i<lenses.getChildCount();i++){
                View b=lenses.getChildAt(i);
                if(b!=moreStops && catalog.millimeters((Float)b.getTag())==mm){selected=i;break;}
            }
            if(moreStops!=null && selected<0)selected=lenses.indexOfChild(moreStops);
            if(highlightedLens!=selected || (moreStops!=null && moreStops.isSelected() && !TextUtils.equals(moreStops.getText(),mm+" mm"))){
                for(int i=0;i<lenses.getChildCount();i++){
                    Button b=(Button)lenses.getChildAt(i);
                    if(b==moreStops && i!=selected){b.setSelected(false);b.setTextColor(MUTE);label(b,"···");}
                    else markFocal(b,b==moreStops?mm:catalog.millimeters((Float)b.getTag()),i==selected);
                }
                highlightedLens=selected;
            }
        }
        boolean busy=engine.busy();
        String focal=trialStart!=0?"温升测量中":engine.reading!=null?engine.reading.summary:catalog==null?"":"正在读镜头";
        String primary=focal;
        if(ring==Ring.FOCUS){
            String distance=engine.manualLabel();
            primary=engine.focusLimit()<=0?"当前镜头不支持手动对焦":distance.isEmpty()?"转环开始手动对焦":distance;
        }else if(ring==Ring.EV)
            primary=engine.pro.fixed()?"手动曝光":engine.exposureSupported()?String.format(Locale.CHINA,"曝光 %+.1f EV",engine.exposureEv()):"当前镜头不支持曝光补偿";
        String status=primary+(engine.fpsMax()>0?"   /   ≤"+engine.fpsMax()+" fps":"");
        if(busy)status="正在拍摄";
        else if(saves.pending>0)status=primary+"   /   后台处理 "+saves.pending+" 张";
        if(!TextUtils.equals(hint.getStateDescription(),status))hint.setStateDescription(status);
        float ev=engine.exposureEv();meter.setEv(ev);
        String label=busy?"拍摄中":saves.pending>0?"处理中":
                ring==Ring.FOCUS&&engine.focusPercent()>=0?engine.focusPercent()+"%":
                engine.pro.fixed()?"手动":String.format(Locale.ROOT,"%+.1f EV",ev);
        if(!TextUtils.equals(hint.getText(),label))hint.setText(label);
    }
    private void changeZoom(float requested){
        if(idle||tooHot())return;
        selectCamera(requested,raw);
    }
    private boolean selectCamera(float requested,boolean withRaw){
        if(engine.portrait!=null||catalog==null||engine.busy())return false;
        float z=Math.max(catalog.min,Math.min(catalog.max,requested));CameraCatalog.Lens lens=catalog.choose(z,withRaw);
        if(lens==null){flash(withRaw?"此焦段未提供 RAW，可切回 JPEG":"此焦段未开放");return false;}
        raw=withRaw;
        boolean same=lens==engine.lens && raw==engine.rawWanted;
        Size size=same?engine.jpegSize:savedSize(lens);
        if(same && zoom==z)return true;
        if(lens!=engine.lens)detachLive();
        if(zoom!=z)prefs.edit().putInt("last_focal_mm",catalog.millimeters(z)).apply();
        zoom=z;engine.select(lens,z,raw,size,same?engine.rawSize:savedRaw(lens));armIdle();
        if(same && trialStart==0){updateZoomDisplay();updateAids();return true;}
        stage.format(lens,size,ASPECTS[ratio]);syncCamera();changed();return true;
    }
    private void turnRing(float steps){
        if(!resumed || idle || tooHot() || engine.busy() || !hasWindowFocus())return;
        if(reverseRing)steps=-steps;
        armIdle();
        if(engine.portrait!=null){
            if(engine.portrait.adjustable && engine.ready() && !apertureRuler.held()){
                ringStrength=Math.max(0,Math.min(100,ringStrength+steps*2));int value=Math.round(ringStrength);
                if(value!=engine.portrait.strength){drawStrength(value);engine.portraitStrength(value);apertureRuler.syncValue(value);}
            }
            return;
        }
        if(proPanel.editing()){proPanel.turnRing(steps);return;}
        if(ring!=Ring.ZOOM && !engine.canFocus())return;
        switch(ring){
        case ZOOM:
            if(ringStops*steps<0)ringStops=0;
            ringStops+=steps;
            if(Math.abs(ringStops)>=1){int ticks=(int)ringStops;ringStops-=ticks;step(ticks,false);}
            break;
        case FOCUS:engine.turnFocus(steps);break;
        case EV:engine.turnExposure(steps);break;
        case OFF:break;
        }
    }
    private void ringTargetChanged(){
        grip.clearMotion();ringStops=0;
        engine.cancelManualProbe();
        grip.enable(resumed && permitted() && catalog!=null && !idle && !tooHot() && (ring!=Ring.OFF || proPanel.editing() || engine.portrait!=null && engine.portrait.adjustable));
        boolean editing=lookStrip.open() || proPanel.editing() || engine.portrait!=null;
        if(android.os.Build.VERSION.SDK_INT>=33 && editing && removeEditorBack==null)
            removeEditorBack=EditorBack.register(this);
        if(!editing && removeEditorBack!=null){removeEditorBack.run();removeEditorBack=null;}
    }
    private Runnable removeEditorBack;
    @android.annotation.TargetApi(33)
    private static final class EditorBack {
        static Runnable register(CameraActivity app){
            android.window.OnBackInvokedCallback callback=app::closeEditor;
            android.window.OnBackInvokedDispatcher dispatcher=app.getOnBackInvokedDispatcher();
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
            return ()->dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }
    @Override public void onBackPressed(){
        if(lookStrip.open() || engine!=null && engine.portrait!=null || proPanel!=null && proPanel.editing())closeEditor();
        else super.onBackPressed();
    }
    private void closeEditor(){
        if(lookStrip.open()){closeLooks();return;}
        if(engine.portrait!=null){if(!engine.busy())leavePortrait();}
        else proPanel.collapse();
    }
    AlertDialog.Builder dialogBuilder(){
        return new AlertDialog.Builder(this){
            @Override public AlertDialog create(){
                AlertDialog dialog=super.create();
                dialog.setOnShowListener(d->dialogDesk=new java.lang.ref.WeakReference<>(DialogDesk.attach(dialog,orientation)));
                return dialog;
            }
        };
    }
    private void settingsGroup(LinearLayout list,String title){
        LinearLayout section=strip(Color.TRANSPARENT);
        section.setPadding(dp(6),dp(7),dp(6),0);list.addView(section,-1,dp(37));
        TextView label=text(title,12,MUTE);label.setLetterSpacing(.105f);
        label.setTypeface(Typeface.create(getResources().getFont(R.font.interface_text),550,false));
        section.addView(label);
        View rule=new View(this);rule.setBackgroundColor(CameraStyle.RULE);
        LinearLayout.LayoutParams width=new LinearLayout.LayoutParams(0,1,1);width.leftMargin=dp(14);section.addView(rule,width);
    }
    private Switch settingToggle(LinearLayout list,String title,boolean checked){
        Switch sw=new Switch(this);sw.setText(title);sw.setTextColor(TEXT);
        sw.setTextSize(15);sw.setTypeface(getResources().getFont(R.font.interface_text));
        sw.setPadding(dp(6),0,dp(6),0);sw.setChecked(checked);CameraStyle.toggle(sw,true);
        list.addView(sw,-1,dp(48));return sw;
    }
    private void settingsMenu(){
        LinearLayout options=new LinearLayout(this);options.setOrientation(LinearLayout.VERTICAL);
        options.setPadding(dp(14),0,dp(14),dp(14));
        ScrollView scroll=new ScrollView(this);scroll.addView(options);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout top=strip(Color.TRANSPARENT);top.setPadding(dp(20),dp(10),dp(8),dp(6));
        TextView title=text("相机设置",20,TEXT);
        title.setTypeface(getResources().getFont(R.font.folio_text));title.setLetterSpacing(.05f);
        Drawable logo=getDrawable(R.drawable.chroma_header);logo.setBounds(0,0,dp(29),dp(29));
        title.setCompoundDrawables(logo,null,null,null);title.setCompoundDrawablePadding(dp(9));
        top.addView(title,new LinearLayout.LayoutParams(0,dp(48),1));
        TextView done=text("完成",15,TEXT);done.setGravity(Gravity.CENTER);done.setFocusable(true);
        done.setBackground(CameraStyle.bodyKey(done,2,7,7));CameraStyle.left(done,CameraGlyph.Symbol.CHECK,16,4,TEXT);
        done.setPadding(dp(10),0,dp(6),0);top.addView(done,dp(74),dp(48));
        AlertDialog dialog=dialogBuilder().setCustomTitle(top).setView(scroll).create();
        done.setOnClickListener(v->dialog.dismiss());
        settingsGroup(options,"拍摄与保存");
        settingsRow(options,"常用焦段",catalog==null?"":(selectedStops==null?catalog.defaultStops.size():selectedStops.size())+" 档",()->{dialog.dismiss();focalMenu();}).setEnabled(catalog!=null);
        settingsRow(options,"保存像素",engine.jpegSize==null?"":(highestPixels?"自动 · ":"")+frameMegapixels(engine.jpegSize),
                ()->{dialog.dismiss();pixelMenu();}).setEnabled(engine.lens!=null);
        if(raw && engine.rawSize!=null)settingsRow(options,"DNG 保存像素",PhotoSizes.megapixels(engine.rawSize.getWidth(),engine.rawSize.getHeight()),
                ()->{dialog.dismiss();rawSizeMenu();});
        Switch frame=settingToggle(options,"白框水印",whiteFrame);
        frame.setOnCheckedChangeListener((v,checked)->setWhiteFrame(checked));
        LinearLayout paper=strip(Color.TRANSPARENT);paper.setPadding(dp(6),0,dp(6),dp(10));
        ImageView signature=new ImageView(this);signature.setBackgroundColor(Color.WHITE);
        signature.setPadding(dp(7),0,dp(7),0);signature.setImageResource(R.drawable.chroma_signature);
        signature.setScaleType(ImageView.ScaleType.FIT_CENTER);paper.addView(signature,dp(86),dp(32));
        TextView sampleInfo=text("只在 JPEG 画面外加框，DNG 保留原件。",12,MUTE);
        sampleInfo.setPadding(dp(12),0,0,0);paper.addView(sampleInfo,new LinearLayout.LayoutParams(0,-2,1));
        options.addView(paper);
        settingsGroup(options,"对焦");
        Switch auto=settingToggle(options,"自动主体追焦",autoWanted);
        TextView autoHelp=text(engine.autoSupported()?"自动识别人和宠物，白框跟随主体。轻点可指定焦点。":"当前镜头未开放连续区域追焦，切换到支持的镜头后生效。",13,MUTE);
        autoHelp.setPadding(dp(6),0,dp(6),dp(9));autoHelp.setLineSpacing(dp(2),1);options.addView(autoHelp);
        auto.setOnCheckedChangeListener((v,checked)->{
            autoWanted=checked;autoFailed=false;
            prefs.edit().putBoolean(PREF_AUTO_TRACK,checked).apply();
            if(trialStart!=0)endTrial("取景参数变化");
            syncAutomatic();
        });
        Switch faces=settingToggle(options,"人脸优先",engine.faceWanted);
        faces.setOnCheckedChangeListener((v,checked)->{
            prefs.edit().putBoolean("face_priority",checked).apply();engine.setFacePriority(checked);
        });
        TextView trackHelp=text("开启人脸优先或自动主体追焦后，可双击指定追焦对象。",13,MUTE);
        trackHelp.setPadding(dp(6),0,dp(6),dp(9));trackHelp.setLineSpacing(dp(2),1);options.addView(trackHelp);
        settingsGroup(options,"取景器");
        settingsRow(options,"构图辅助线",grid.label,()->{dialog.dismiss();gridMenu();});
        Switch meter=settingToggle(options,"亮度直方图",histogram);
        meter.setOnCheckedChangeListener((v,checked)->{
            if(trialStart!=0)endTrial("取景参数变化");
            histogram=checked;prefs.edit().putBoolean("histogram",checked).apply();updateAids();
        });
        Switch panel=settingToggle(options,"专业参数栏",showProfessional);
        panel.setOnCheckedChangeListener((v,checked)->{
            setProfessional(checked);
        });
        settingsRow(options,"镜头实况",engine.reading==null?"查看":engine.reading.summary,()->{dialog.dismiss();opticsMenu();});
        settingsGroup(options,"机身与手柄");
        settingsRow(options,"手柄拨轮",dial.label,()->{dialog.dismiss();dialMenu();});
        settingsRow(options,"机身环",ring.label,()->{dialog.dismiss();ringMenu();});
        settingsRow(options,"机身环转向",reverseRing?"逆时针增大":"顺时针增大",()->{dialog.dismiss();ringDirection();});
        dialog.show();
    }
    private String sizeKey(CameraCatalog.Lens l){return "jpeg_size."+l.deviceId()+"."+l.id+(raw?".raw":".jpeg");}
    private String rawSizeKey(CameraCatalog.Lens l){return "dng_size."+l.deviceId()+"."+l.id;}
    private Size savedRaw(CameraCatalog.Lens l){return raw?PhotoSizes.resolve(l.pixels.raw,prefs.getString(rawSizeKey(l),""),l.raw):null;}
    private String frameMegapixels(Size size){
        Rect frame=PhotoStore.crop(size.getWidth(),size.getHeight(),ASPECTS[ratio]);
        return PhotoSizes.megapixels(frame.width(),frame.height());
    }
    private String streamKey(CameraCatalog.Lens l,Size dng){
        return l.deviceId()+"/"+l.id+"/"+dng+"/"+(table!=null&&liveWanted);
    }
    private Size selectSize(CameraCatalog.Lens l,Size dng){
        if(highestPixels){
            Set<Size> rejected=rejectedSizes.getOrDefault(streamKey(l,dng),Collections.emptySet());
            Size best=l.pixels.bestForFrame(dng,ASPECTS[ratio],rejected);
            if(best!=null)return best;
            return l.pixels.defaultJpeg(dng);
        }
        return l.pixels.resolve(prefs.getString(sizeKey(l),""),dng);
    }
    private Size savedSize(CameraCatalog.Lens l){return selectSize(l,savedRaw(l));}
    private void applySizes(CameraCatalog.Lens l){
        engine.select(l,zoom,raw,savedSize(l),savedRaw(l));stage.format(l,engine.jpegSize,ASPECTS[ratio]);changed();
    }
    private void rawSizeMenu(){
        CameraCatalog.Lens l=engine.lens;if(l==null || !raw)return;
        List<Size> sizes=l.pixels.raw;String[] rows=new String[sizes.size()];
        for(int i=0;i<sizes.size();i++){
            Size size=sizes.get(i),jpeg=selectSize(l,size);
            rows[i]=PhotoSizes.dimensions(size.getWidth(),size.getHeight())+(size.equals(l.raw)?" · 默认":"")
                    +(l.pixels.maximum(jpeg,size)?" · 高像素模式":"");
            if(!jpeg.equals(engine.jpegSize))rows[i]+="\n配套 JPEG "+PhotoSizes.dimensions(jpeg.getWidth(),jpeg.getHeight());
        }
        dialogBuilder().setTitle("DNG 保存像素").setSingleChoiceItems(rows,sizes.indexOf(engine.rawSize),(d,i)->{
            d.dismiss();if(engine.lens!=l || !raw || engine.busy())return;
            prefs.edit().putString(rawSizeKey(l),sizes.get(i).toString()).apply();applySizes(l);armIdle();
        }).setNegativeButton("关闭",null).show();
    }
    private void pixelMenu(){
        CameraCatalog.Lens l=engine.lens;if(l==null)return;
        Size dng=engine.rawSize;
        List<Size> sizes=l.pixels.choices(dng);String[] rows=new String[sizes.size()+1];
        Size best=l.pixels.bestForFrame(dng,ASPECTS[ratio],Collections.emptySet());
        rows[0]="各镜头优先最高像素\n当前画幅最高 "+PhotoSizes.frameLabel(best,ASPECTS[ratio]);
        Set<Size> rejected=rejectedSizes.getOrDefault(streamKey(l,dng),Collections.emptySet());
        for(int i=0;i<sizes.size();i++){
            Size size=sizes.get(i);
            String type=(size.equals(l.pixels.defaultJpeg(dng))?" · 均衡":"")+(l.pixels.maximum(size,dng)?" · 高像素模式":"");
            if(rejected.contains(size))type+=" · 此组合被相机拒绝";
            rows[i+1]=PhotoSizes.dimensions(size)+type+PhotoSizes.cropLabel(size,ASPECTS[ratio]);
        }
        String title="JPEG 保存像素（"+RATIOS[ratio]+"）";
        dialogBuilder().setTitle(title).setSingleChoiceItems(rows,highestPixels?0:1+sizes.indexOf(engine.jpegSize),(dialog,i)->{
            dialog.dismiss();
            if(engine.lens!=l || engine.busy())return;
            highestPixels=i==0;
            SharedPreferences.Editor edit=prefs.edit().putBoolean("highest_frame_pixels",highestPixels);
            if(i>0)edit.putString(sizeKey(l),sizes.get(i-1).toString());
            else rejectedSizes.remove(streamKey(l,dng));
            edit.apply();applySizes(l);armIdle();
        }).setNegativeButton("关闭",null).show();
    }
    private void dialMenu(){
        Dial[] choices=Dial.values();String[] rows=new String[choices.length];
        for(int i=0;i<rows.length;i++)rows[i]=choices[i].label;
        dialogBuilder().setTitle("手柄拨轮 · 每格切下一档").setSingleChoiceItems(rows,dial.ordinal(),(d,i)->{
            dial=choices[i];prefs.edit().putString("grip_dial",dial.name()).apply();d.dismiss();
        }).setNegativeButton("关闭",null).show();
    }
    private void ringDirection(){
        String[] labels={"顺时针增大","逆时针增大"};
        dialogBuilder().setTitle("机身环转向（从镜头一侧看）")
                .setSingleChoiceItems(labels,reverseRing?1:0,(d,i)->{
                    grip.clearMotion();reverseRing=i==1;prefs.edit().putBoolean("reverse_ring",reverseRing).apply();d.dismiss();
                    flash(labels[i]+" · 焦距变长 / 焦点移近 / 曝光补偿增加");
                }).setNegativeButton("关闭",null).show();
    }
    private String opticsInfo(){
        String live=engine.reading==null?"等候相机回报":engine.reading.detail;
        String last=prefs.getString("last_optics","");
        String sizes="";
        if(engine.lens!=null && engine.jpegSize!=null){
            CameraCatalog.Lens l=engine.lens;
            sizes="\nJPEG 请求 "+PhotoSizes.dimensions(engine.jpegSize)
                    +"\n"+RATIOS[ratio]+" 预计成片 "+PhotoSizes.frameLabel(engine.jpegSize,ASPECTS[ratio])
                    +"\n"+l.pixels.limitsLabel(engine.rawSize,ASPECTS[ratio]);
        }
        return "当前取景\n"+live+"\n系统人脸优先 · "+engine.faceStatus()+sizes+(last.isEmpty()?"":"\n\n最近保存的照片\n"+last);
    }
    private void opticsMenu(){
        opticsDialog=dialogBuilder().setTitle("镜头实况").setMessage(opticsInfo())
                .setPositiveButton("关闭",null).setNeutralButton("复制",(d,i)->{
                    getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("镜头实况",opticsInfo()));
                }).create();
        opticsDialog.setOnDismissListener(d->{opticsDialog=null;if(!dead)updateAids();});
        opticsDialog.show();updateAids();
    }
    private View settingsRow(LinearLayout list,String name,String value,Runnable click){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6),0,dp(6),0);list.addView(row,-1,dp(48));
        row.addView(text(name,15,TEXT));
        TextView detail=text(value,13,MUTE);detail.setPadding(dp(12),0,0,0);detail.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        detail.setSingleLine();detail.setEllipsize(TextUtils.TruncateAt.END);weight(row,detail);
        ImageView arrow=new ImageView(this);arrow.setImageDrawable(glyph(CameraGlyph.Symbol.FORWARD,13,0xff86888b));
        arrow.setScaleType(ImageView.ScaleType.CENTER);arrow.setPadding(dp(6),0,0,0);row.addView(arrow,dp(20),-1);
        android.util.TypedValue ripple=new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true);row.setBackgroundResource(ripple.resourceId);
        row.setFocusable(true);row.setOnClickListener(v->click.run());
        return row;
    }
    private void gridMenu(){
        CameraStage.Grid[] choices=CameraStage.Grid.values();String[] labels=new String[choices.length];
        for(int i=0;i<labels.length;i++)labels[i]=choices[i].label;
        dialogBuilder().setTitle("构图辅助线").setSingleChoiceItems(labels,grid.ordinal(),(dlg,i)->{
            grid=choices[i];prefs.edit().putString("grid",grid.name()).apply();updateAids();dlg.dismiss();
        }).setNegativeButton("取消",null).show();
    }
    private void focalMenu(){
        if(catalog==null)return;
        ArrayList<Integer> stops=new ArrayList<>(catalog.focalStops.keySet());
        String[] labels=new String[stops.size()];boolean[] checked=new boolean[stops.size()];
        for(int i=0;i<stops.size();i++){int mm=stops.get(i);labels[i]=mm+" mm";checked[i]=showStop(mm);}
        dialogBuilder().setTitle("常用焦段（全画幅等效）")
                .setMultiChoiceItems(labels,checked,(dlg,i,on)->checked[i]=on)
                .setNeutralButton("恢复默认",(dlg,i)->{
                    selectedStops=null;prefs.edit().remove("focal_stops").apply();rebuildSelectedPresets();
                }).setPositiveButton("保存",(dlg,i)->{
                    Set<String> chosen=new HashSet<>();for(int k=0;k<stops.size();k++)if(checked[k])chosen.add(String.valueOf(stops.get(k)));
                    if(chosen.isEmpty())chosen.add(String.valueOf(catalog.millimeters(1)));
                    selectedStops=chosen;prefs.edit().putStringSet("focal_stops",chosen).apply();rebuildSelectedPresets();
                }).setNegativeButton("取消",null).show();
    }
    private void ringMenu(){
        Ring[] choices=Ring.values();String[] labels=new String[choices.length];
        for(int i=0;i<choices.length;i++){
            Ring c=choices[i];
            boolean unavailable=c==Ring.FOCUS&&engine.focusLimit()<=0 || c==Ring.EV&&!engine.exposureSupported();
            labels[i]=c.label+(unavailable?" · 当前镜头不可用":"");
        }
        AlertDialog.Builder d=dialogBuilder().setTitle("机身环功能")
                .setSingleChoiceItems(labels,ring.ordinal(),(dialog,i)->{
                    Ring selected=choices[i];
                    if(selected==Ring.FOCUS&&engine.focusLimit()<=0 || selected==Ring.EV&&!engine.exposureSupported()){
                        flash("此镜头未开放"+selected.label);return;
                    }
                    if(ring!=selected)engine.leaveManualFocus();
                    grip.clearMotion();ring=selected;prefs.edit().putString("ring",ring.name()).apply();
                    dialog.dismiss();syncCamera();updateZoomDisplay();
                    if(ring==Ring.FOCUS)flash("转环调焦，半按快门或轻点画面可恢复自动对焦");
                }).setNegativeButton("关闭菜单",null).setPositiveButton("转向",(dlg,i)->ringDirection());
        if(engine.exposureEv()!=0f)d.setNeutralButton("曝光归零",(dlg,i)->engine.resetExposure());
        d.show();
    }
    private void step(int dir,boolean wrap){
        if(catalog==null)return;
        NavigableMap<Integer,Float> stops=dir>0?catalog.focalStops:catalog.focalStops.descendingMap();
        int current=catalog.millimeters(zoom),remaining=Math.abs(dir);Float first=null,last=null;
        for(Map.Entry<Integer,Float> stop:stops.entrySet()){
            if(!showStop(stop.getKey()) || catalog.choose(stop.getValue(),raw)==null)continue;
            if(first==null)first=stop.getValue();
            if(Integer.compare(stop.getKey(),current)==Integer.signum(dir)){last=stop.getValue();if(--remaining==0){changeZoom(last);return;}}
        }
        if(wrap && first!=null)changeZoom(first);else if(last!=null)changeZoom(last);
    }

    private float batteryTemperature(){
        Intent battery=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery==null||!battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)?Float.NaN:
                battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10f;
    }
    private String tempText(float value){return Float.isNaN(value)?"未提供":String.format(Locale.CHINA,"%.1f °C",value);}
    private String heatLevel(int level){
        String[] names={"正常","轻度","中度","严重","危急","紧急","关机"};
        return names[Math.min(names.length-1,Math.max(level,0))];
    }
    private void beginTrial(){
        if(!resumed || !engine.ready() || saves.pending!=0 || loading)return;
        trialStart=SystemClock.elapsedRealtime();trialBattery=batteryTemperature();trialPeak=thermal;
        trialLive=liveReady;trialFps=engine.fpsMax();trialLow=lowFps;
        trialTable=table;trialZoom=zoom;trialRatio=ratio;trialRaw=raw;
        main.removeCallbacks(park);main.postDelayed(trialDone,TRIAL_MS);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        flash("开始 5 分钟取景测量");changed();
    }
    private void endTrial(String reason){
        if(trialStart==0)return;
        int seconds=(int)((SystemClock.elapsedRealtime()-trialStart)/1000);
        String record=reason+" · "+seconds/60+" 分 "+seconds%60+" 秒 · "+catalog.focalText(trialZoom)+(histogram?" · 直方图开":"")
                +" · ≤"+trialFps+" fps\n"+tempText(trialBattery)+" → "+tempText(batteryTemperature())+" · 最高热状态 "+heatLevel(trialPeak);
        prefs.edit().putString(trialLive?"trial_gpu":"trial_native",record).apply();
        trialStart=0;trialTable=null;main.removeCallbacks(trialDone);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);armIdle();
        if(resumed){flash("温升测量"+reason+"，可在取景与温度中查看");changed();}
    }
    private void heatMenu(){
        long seconds=(SystemClock.elapsedRealtime()-foregroundStart)/1000;
        String text="取景方式  "+(liveReady && gradedPreview()?"实时 LUT":engine.portrait!=null?"系统人像":"原生预览")+"\n系统热状态  "+heatLevel(thermal)
                +"\n电池温度  "+tempText(startBattery)+" → "+tempText(batteryTemperature())
                +"\n本次回到前台后  "+seconds/60+" 分 "+seconds%60+" 秒";
        if(getDisplay()!=null)text+=String.format(Locale.CHINA,"\n当前屏幕刷新率  %.0f Hz",getDisplay().getRefreshRate());
        if(!lastFocus.isEmpty())text+="\n最近对焦  "+lastFocus;
        if(!portraitTiming.isEmpty())text+="\n"+portraitTiming;
        if(engine.lens!=null){
            Size input=engine.portrait!=null?engine.portrait.preview:liveReady?stage.live.sourceSize:engine.lens.preview;
            text+="\n取景输入  "+input.getWidth()+" × "+input.getHeight();
            if(liveReady && gradedPreview() && stage.live!=null)text+="\nLUT 绘制  "+stage.live.renderSize+" · 上限 "+stage.live.frameLimit()+" fps";
            if(liveReady && stage.live!=null && stage.live.measuredFps()>0)
                text+=String.format(Locale.CHINA," · 近期实际绘制 %.1f fps",stage.live.measuredFps());
        }
        if(engine.portrait!=null)text+="\n人像对焦  "+engine.portrait.focusInfo()+"\n人像相机帧率由系统管理。";
        else{
            text+="\n取景目标  "+engine.previewGoal()+" fps";
            android.util.Range<Integer> range=engine.requestedFps();
            if(range!=null)text+=" · 相机请求 "+range.getLower()+"–"+range.getUpper()+" fps";
            if(engine.streamFpsLimit()>0 && engine.streamFpsLimit()<engine.previewGoal())
                text+="\n当前输出组合的标称上限  "+engine.streamFpsLimit()+" fps";
            if(engine.sensorFps()>0)text+=String.format(Locale.CHINA,"\n近期相机实测  %.1f fps",engine.sensorFps());
        }
        String baseline=lastTrial("trial_native"),graded=lastTrial("trial_gpu");
        if(!baseline.isEmpty())text+="\n\n原生预览上次测量\n"+baseline;
        if(!graded.isEmpty())text+="\n\n实时 LUT 上次测量\n"+graded;
        if(trialStart!=0)text+="\n\n测量中 · 已过 "+(SystemClock.elapsedRealtime()-trialStart)/1000+" 秒";
        AlertDialog.Builder dialog=dialogBuilder().setTitle("取景与温度").setMessage(text);
        if(trialStart!=0)dialog.setNegativeButton("结束测量",(d,i)->endTrial("手动结束"));
        else if(engine.ready()&&saves.pending==0&&!loading)dialog.setNegativeButton("测 5 分钟",(d,i)->beginTrial());
        dialog
                .setPositiveButton("关闭",null).setNeutralButton(lowFps?"恢复 60 fps 优先":"优先 15 fps",(d,i)->{
                    lowFps=!lowFps;prefs.edit().putBoolean("low_fps",lowFps).apply();
                    applyPreviewPolicy();syncCamera();changed();
                }).show();
    }
    private String lastTrial(String key){
        String record=prefs.getString(key,"");
        if(catalog==null || !record.contains("×"))return record;
        java.util.regex.Matcher old=java.util.regex.Pattern.compile("([0-9]+(?:\\.[0-9]+)?)×").matcher(record);
        if(!old.find())return record;
        return old.replaceFirst(catalog.focalText(Float.parseFloat(old.group(1))));
    }
    private void selectRatio(int i){
        if(automatic!=null)automatic.reset();
        engine.stopSubject();ratio=i;prefs.edit().putInt("ratio",i).apply();if(engine.lens!=null)stage.format(engine.lens,engine.previewSize(),engine.jpegSize,ASPECTS[i]);changed();
    }
    private void ratioMenu(){
        dialogBuilder().setTitle("照片画幅").setSingleChoiceItems(RATIOS,ratio,(d,i)->{
            selectRatio(i);d.dismiss();
        }).setNegativeButton("关闭",null).show();
    }
    private void formatMenu(){
        boolean supported=catalog!=null&&catalog.choose(zoom,true)!=null;
        String[] items={"JPEG","JPEG + RAW（DNG）"+(supported?"":" · 当前焦段不可用")};
        dialogBuilder().setTitle("保存格式").setSingleChoiceItems(items,raw?1:0,(d,i)->{
            if(i==1&&!supported){flash("此焦段没有公开的 RAW 输出");return;}
            boolean withRaw=i==1;
            if(!selectCamera(zoom,withRaw))return;
            prefs.edit().putBoolean(PREF_RAW,withRaw).apply();d.dismiss();
            if(table!=null && table.preset!=null)flash(raw?"XMP 将在后台从 DNG 显影":"仅保存 JPEG，将使用预览 LUT");
            else if(raw)flash("DNG 保留原始数据，画幅与 LUT 应用于 JPEG");
        }).setNegativeButton("关闭",null).show();
    }
    private void shoot(long eventUptime){
        if(engine==null||!engine.ready()||engine.busy()||loading||!resumed||tooHot()||idle)return;
        armIdle();Integer sensor=engine.lens.c.get(CameraCharacteristics.SENSOR_ORIENTATION);
        int degrees=((sensor==null?90:sensor)+orientation)%360;
        engine.shoot(new PhotoStore.Shot(ASPECTS[ratio],degrees,table,null,engine.rawWanted,eventUptime,whiteFrame));
    }
    @Override public void focusStatus(CameraEngine.Focus status){
        if(dead)return;
        boolean automatic=engine.automaticHalfTarget() || engine.portrait!=null && !engine.portrait.focusRegion;
        stage.showFocus(automatic?CameraEngine.Focus.IDLE:status);
        if(automatic && status!=CameraEngine.Focus.IDLE){
            if(status==CameraEngine.Focus.SYSTEM)flash("系统人像自动选点；关闭光圈可点选对焦");
            else flash((engine.portrait!=null?"系统选点 · ":"手柄半按 · ")+status.label);
        }else if(status!=CameraEngine.Focus.SCANNING && status!=CameraEngine.Focus.IDLE)stage.fadeFocus();
        if(status!=CameraEngine.Focus.IDLE){
            lastFocus=(focusFromGrip?"手柄半按":"屏幕轻触")+" · "+status.label;
            if(!engine.focusTiming.isEmpty())lastFocus+=" · "+engine.focusTiming;
            android.util.Log.i("ChromaAF",lastFocus);
        }
    }
    private boolean focusFromGrip;
    private void aimFocus(float x,float y,boolean half){
        if(engine.lens==null)return;
        PointF p=stage.previewPoint(x,y),sensor=stage.sensorPoint(p.x,p.y);
        if(automatic!=null)automatic.defer(1800);
        focusFromGrip=half;stage.aim(x,y);engine.focusAt(sensor.x,sensor.y,half);armIdle();
    }
    private void trackSubject(float x,float y,SurfaceView source){
        PointF p=stage.previewPoint(x,y),sensor=stage.sensorPoint(p.x,p.y);
        if(!engine.startSubject(sensor.x,sensor.y)){
            aimFocus(x,y,false);flash("此镜头未开放连续区域追焦");return;
        }
        armIdle();stage.showFocus(CameraEngine.Focus.IDLE);stage.aim(x,y);
        tracker=new SubjectTracker(source,p.x,p.y,new SubjectTracker.Listener(){
            public void found(RectF box){
                float u=box.centerX(),v=box.centerY();
                if(!stage.inComposition(u,v)){lost();return;}
                stage.tracking.subject(box);
                stage.aim(stage.surface.getLeft()+u*stage.surface.getWidth(),stage.surface.getTop()+v*stage.surface.getHeight());
                PointF sensor=stage.sensorPoint(u,v);engine.moveSubject(sensor.x,sensor.y);
            }
            public void lost(){engine.stopSubject();flash("已结束追焦，可双击重新选取主体");}
        });
    }
    @Override public void trackingEnded(){
        if(automatic!=null)automatic.reset();
        if(tracker!=null){tracker.close();tracker=null;}
        stage.tracking.subject(null);
    }
    @Override public void faces(RectF[] boxes){
        if(automatic!=null && boxes!=null && boxes.length>0)automatic.defer(600);
        if(boxes!=null)for(int i=0;i<boxes.length;i++)boxes[i]=stage.displayBox(boxes[i]);
        stage.tracking.faces(boxes);
    }
    private void applyPendingHalf(){
        if(!pendingHalf||!engine.canFocus()||!resumed)return;
        pendingHalf=false;focusFromGrip=true;
        if(!engine.holdTouchFocus())aimFocus(stage.frame.getWidth()/2f,stage.frame.getHeight()/2f,true);
        if(!halfKeyDown)engine.releaseHalf();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(engine!=null)syncAutomatic();
        if(grip!=null)grip.clearMotion();
        if(!focused && halfKeyDown && engine!=null){halfKeyDown=false;pendingHalf=false;engine.releaseHalf();}
    }
    private void dialClick(){
        if(engine.portrait!=null)return;
        if(idle || tooHot() || engine.busy() || engine.lens==null)return;
        armIdle();
        switch(dial){
            case EV:
                if(!engine.canFocus())return;
                if(!engine.exposureSupported() || engine.pro.fixed()){flash("当前曝光模式无法调整曝光补偿");return;}
                CameraCatalog.Lens l=engine.lens;
                int limit=Math.max(1,Math.round(1f/l.evStep)),low=Math.max(-limit,l.evRange.getLower()),high=Math.min(limit,l.evRange.getUpper());
                int stride=Math.max(1,Math.round(1f/(3*l.evStep)));
                int now=Math.round(engine.exposureEv()/l.evStep);
                int next=now>=high?low:now<low?low:Math.min(high,now+stride);
                if(now<0 && next>0)next=0;
                engine.exposureValue(next);flash(String.format(Locale.CHINA,"曝光补偿 %+.1f EV",engine.exposureEv()));break;
            case FOCAL:step(1,true);break;
            case RATIO:selectRatio((ratio+1)%RATIOS.length);break;
            case OFF:break;
        }
    }
    static boolean matchesDial(KeyEvent e,InputDevice device){
        return e.getKeyCode()==KeyEvent.KEYCODE_UNKNOWN && e.getScanCode()==240 && device!=null
                && device.getVendorId()==10007 && device.getProductId()==20717;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(engine!=null&&resumed&&hasWindowFocus()){
            int k=e.getKeyCode();boolean down=e.getAction()==KeyEvent.ACTION_DOWN,first=down&&e.getRepeatCount()==0;
            if(k==KeyEvent.KEYCODE_UNKNOWN && matchesDial(e,e.getDevice())){if(first && !e.isCanceled())dialClick();return true;}
            if(k==KeyEvent.KEYCODE_CAMERA){if(first){if(idle){idle=false;syncCamera();changed();}else shoot(e.getEventTime());}armIdle();return true;}
            if(k==KeyEvent.KEYCODE_FOCUS){
                if(first && !tooHot() && !halfKeyDown){
                    halfKeyDown=true;pendingHalf=true;
                    if(idle){idle=false;syncCamera();changed();}
                    applyPendingHalf();
                }else if(e.getAction()==KeyEvent.ACTION_UP){
                    halfKeyDown=false;engine.releaseHalf();
                }
                armIdle();return true;
            }
            if(k==KeyEvent.KEYCODE_ZOOM_IN||k==KeyEvent.KEYCODE_ZOOM_OUT){if(first)step(k==KeyEvent.KEYCODE_ZOOM_IN?1:-1,false);return true;}
        }
        return super.dispatchKeyEvent(e);
    }
    private void togglePortrait(){
        if(engine.busy()||probingPortrait || engine.lens==null || engine.jpegSize==null)return;
        if(engine.portrait!=null){leavePortrait();return;}
        if(Build.VERSION.SDK_INT<31){portraitUnavailable("此 Android 版本未提供系统人像扩展。");return;}
        if(catalog==null)return;
        final CameraCatalog.Lens current=engine.lens;
        final float requested=zoom;final Size desired=engine.jpegSize;
        List<CameraCatalog.Lens> cameras=new ArrayList<>(catalog.all);
        final int token=++portraitProbe;portraitTappedAt=SystemClock.elapsedRealtime();probingPortrait=true;changed();
        portraitWorker.execute(()->{
            PortraitMode found=null;String message="系统未向 "+getString(R.string.app_name)+" 开放可同时取景和输出 JPEG 的后置人像扩展。";
            try{
                if(portraitOptions==null)portraitOptions=PortraitMode.discover(engine.manager,cameras);
                found=PortraitMode.find(portraitOptions,current,requested,desired);
            }
            catch(Exception e){message=CameraEngine.reason(e);}
            final PortraitMode mode=found;final String reason=message;
            main.post(()->{
                if(token!=portraitProbe)return;
                probingPortrait=false;
                if(dead || !resumed || isFinishing())return;
                if(engine.busy() || loading || current!=engine.lens || requested!=zoom || !desired.equals(engine.jpegSize) || idle || tooHot()){
                    portraitTappedAt=0;changed();return;
                }
                if(mode==null){portraitTappedAt=0;changed();portraitUnavailable(reason);return;}
                enterPortrait(mode);
            });
        });
    }
    private void portraitUnavailable(String reason){
        dialogBuilder().setTitle("虚拟光圈不可用").setMessage(reason).setPositiveButton("知道了",null).show();
    }
    private void enterPortrait(PortraitMode mode){
        portraitSetupAt=SystemClock.elapsedRealtime();portraitTiming="";
        proPanel.collapse();returnLens=engine.lens;returnZoom=zoom;returnJpeg=engine.jpegSize;returnRaw=engine.rawSize;
        portraitNative=false;
        mode.strength=Math.max(0,Math.min(100,prefs.getInt("portrait_strength",50)));ringStrength=mode.strength;
        zoom=mode.lens.base*mode.zoomRatio;
        engine.switchPortrait(mode,mode.lens,zoom,mode.jpeg,false,null);
        stage.format(mode.lens,mode.preview,mode.jpeg,ASPECTS[ratio]);
        normalShelf.setVisibility(View.GONE);portraitShelf.setVisibility(View.VISIBLE);
        apertureRuler.setVisibility(mode.adjustable?View.VISIBLE:View.GONE);
        automaticPortrait.setVisibility(mode.adjustable?View.GONE:View.VISIBLE);
        if(mode.adjustable){
            ParameterRuler.Scale scale=new ParameterRuler.Scale();
            for(int n=0;n<=100;n++)scale.add(n,String.valueOf(n),n%10==0?String.valueOf(n):null,7,null,"虚化强度 "+n);
            apertureRuler.bind(scale,mode.strength);
        }
        drawStrength(mode.adjustable?mode.strength:-1);ringTargetChanged();armIdle();syncCamera();changed();
        flash("系统人像 · "+catalog.focalText(zoom)+" · JPEG");
    }
    private void drawStrength(int value){
        if(engine.portrait==null)return;
        apertureLabel.setText(catalog.focalText(zoom)+(value<0?"":"\n虚化 "+value));apertureIcon.state(true,value,true);
        if(engine.ready())apertureButton.setStateDescription(value<0?"自动虚化":"虚化强度 "+value);
    }
    private void applyStrength(int value,boolean released){
        if(engine.portrait==null||!engine.portrait.adjustable || engine.busy())return;
        ringStrength=value;engine.portraitStrength(value);armIdle();
        if(released)prefs.edit().putInt("portrait_strength",value).apply();
        apertureButton.setStateDescription("虚化强度 "+value);
    }
    private void leavePortrait(){
        if(engine.portrait==null)return;
        portraitTappedAt=0;
        if(engine.portrait.adjustable)prefs.edit().putInt("portrait_strength",engine.portrait.strength).apply();
        zoom=returnZoom;
        engine.switchPortrait(null,returnLens,zoom,returnJpeg,raw,returnRaw);
        stage.format(returnLens,returnJpeg,ASPECTS[ratio]);returnLens=null;portraitNative=false;
        portraitShelf.setVisibility(View.GONE);normalShelf.setVisibility(View.VISIBLE);apertureRuler.clear();apertureIcon.state(false,0,true);
        ringTargetChanged();armIdle();syncCamera();changed();
    }
    private void lookMenu(){
        if(lookStrip.open()){closeLooks();return;}
        proPanel.collapse();stripNative=false;
        if(!lookStrip.show(lutId)){openLibrary();return;}
        ringTargetChanged();syncCamera();changed();
    }
    private void closeLooks(){
        if(!lookStrip.open())return;
        lookStrip.hide();ringTargetChanged();
        if(!engine.busy())syncCamera();else resyncAfterCapture=true;
        changed();
    }
    private long openedRevision;
    private void openLibrary(){
        if(engine.busy() || loading)return;
        lookStrip.hide();ringTargetChanged();
        openedRevision=lookLibrary.revision(lutId);
        startActivityForResult(new Intent(this,LookActivity.class).putExtra(LookActivity.EXTRA_RAW,engine.rawWanted),22);
    }
    void selectLook(String id){
        if(engine.busy())return;
        if(id.equals(lutId)){
            if(loading){lutGeneration++;loading=false;changed();}
            return;
        }
        if(!id.isEmpty()){loadLook(id,null,false);return;}
        lutGeneration++;loading=false;clearLook();
    }
    private void clearLook(){
        table=null;lutName="";lutId="";prefs.edit().remove("lut").apply();syncCamera();changed();
    }
    @Override protected void onActivityResult(int code,int result,Intent intent){
        super.onActivityResult(code,result,intent);
        if(code!=22)return;
        liveWanted=prefs.getBoolean("live_preview",true);
        String current=prefs.getString("lut","");
        if(!lutId.isEmpty() && current.isEmpty())selectLook("");
        if(!lutId.isEmpty())lutName=lookLibrary.name(lutId);
        lookStrip.libraryChanged();
        String next=result==RESULT_OK && intent!=null && intent.hasExtra("look")?intent.getStringExtra("look"):lutId;
        if(!lutId.equals(next))selectLook(next);
        else if(lutId.endsWith(".xmp") && openedRevision!=lookLibrary.revision(lutId))loadLook(lutId,null,false);
        changed();
    }
    private void loadLook(String id,Uri source,boolean external){
        int generation=++lutGeneration;loading=true;changed();
        writer.execute(()->{
            String selected=id, name=null, fault=null;
            Cube parsed=null;
            try{
                if(source==null){
                    parsed=lookLibrary.read(id);
                }else{
                    LookImport imported=LookImport.copy(this,source,external);
                    parsed=imported.table;selected=imported.id;name=imported.name;
                }
                lookLibrary.remember(selected,name,parsed);
            }catch(SecurityException e){fault="没有文件读取权限，请从发送文件的应用重新打开";}
            catch(Exception|OutOfMemoryError e){fault=CameraEngine.reason(e);}
            final Cube chosen=parsed;final String key=selected,why=fault;
            main.post(()->{
                if(dead||generation!=lutGeneration)return;
                loading=false;
                if(external)openIntentHandled=true;
                if(why!=null){
                    flash("LUT 未载入："+why);
                    if(source!=null && table==null)restoreLook();
                }else{
                    table=chosen;lutName=lookLibrary.name(key);lutId=key;prefs.edit().putString("lut",key).apply();
                    syncCamera();
                    if(chosen.preset!=null){
                        String mode=engine.rawWanted?"RAW 后台显影":"JPEG 调色 · 不保存 DNG";
                        if(external && !chosen.preset.summary().isEmpty() && resumed)
                            dialogBuilder().setTitle(lutName).setMessage(mode+"\n\n"+chosen.preset.summary()).setPositiveButton("好",null).show();
                        else if(!lookStrip.open())flash(lutName+" · "+mode);
                    }else if(external)flash("已导入并选用 "+lutName);
                }
                changed();
            });
        });
    }
    @Override public void controlsChanged(){
        if(dead)return;
        updateAids();
        if(trialStart!=0)endTrial("取景参数变化");else updateZoomDisplay();
    }
    @Override public void meterChanged(){
        if(dead)return;
        if(!raw && engine.readingsAtZoom>=2 && engine.canFocus() && engine.reading!=null
                && catalog.preferMeasuredAlternative(engine.lens,zoom,engine.reading)){changeZoom(zoom);return;}
        updateAids();updateZoomDisplay();
        if(opticsDialog!=null)opticsDialog.setMessage(opticsInfo());
    }
    @Override public boolean routeRejected(){
        if(engine.portrait!=null)return false;
        CameraCatalog.Lens failed=engine.lens;
        if(failed==null||catalog==null||!resumed||idle||tooHot()||engine.busy())return false;
        if(raw)failed.rejectRaw=true;else failed.rejectJpeg=true;
        if(catalog.choose(zoom,raw)==null){
            if(raw)failed.rejectRaw=false;else failed.rejectJpeg=false;
            return false;
        }
        changeZoom(zoom);return true;
    }
    @Override public void notice(String text){flash(text);}
    @Override public void exportError(){
        if(dead||!resumed)return;
        String reason=prefs.getString("export_error","");
        if(!reason.isEmpty()){prefs.edit().remove("export_error").apply();flash(reason);}
    }
    @Override public void cameraError(String text){error=text;flash(text);}
    @Override public boolean sizeRejected(boolean shotLost){
        CameraCatalog.Lens l=engine.lens;
        if(l==null)return false;
        if(highestPixels){
            Set<Size> rejected=rejectedSizes.computeIfAbsent(streamKey(l,engine.rawSize),k->new HashSet<>());
            rejected.add(engine.jpegSize);
            Size next=l.pixels.bestForFrame(engine.rawSize,ASPECTS[ratio],rejected);
            if(next!=null){
                applySizes(l);flash((shotLost?"本次未保存，请重拍。":"")+"相机拒绝上一档，正在尝试 "+PhotoSizes.dimensions(next));return true;
            }
            if(!raw || Objects.equals(l.raw,engine.rawSize))return false;
            prefs.edit().remove(rawSizeKey(l)).apply();
        }else if(!engine.jpegSize.equals(l.pixels.defaultJpeg(engine.rawSize)))prefs.edit().remove(sizeKey(l)).apply();
        else if(raw && !Objects.equals(l.raw,engine.rawSize))prefs.edit().remove(rawSizeKey(l)).apply();
        else return false;
        applySizes(l);
        flash((shotLost?"本次未保存，请重拍。":"")+"相机拒绝此尺寸组合，已调整为兼容尺寸");return true;
    }
    @Override public void rawRejected(){
        raw=false;engine.select(engine.lens,zoom,false,savedSize(engine.lens),null);
        stage.format(engine.lens,engine.jpegSize,ASPECTS[ratio]);
        flash("此镜头不支持 JPEG + RAW 组合，本次暂用 JPEG");changed();
    }
    @Override public void saved(PhotoStore.Output out,boolean withRaw){
        if(out.proof!=null){out.proof.recycle();return;}
        if(!dead&&resumed)refreshThumbnail(out.jpeg);
        if(!dead && resumed && !out.development.isEmpty()){flash(out.development);return;}
        if(!dead&&resumed&&saves.pending==0)
            flash((withRaw?"已保存 JPEG 和 DNG":"已保存 JPEG")+(out.framed?" · 白框 ":" · ")+out.width+" × "+out.height);
    }
    private final Runnable hideBanner=()->{if(banner!=null)banner.setVisibility(View.GONE);};
    private void flash(String text){
        if(dead||banner==null)return;
        banner.setText(text);banner.setVisibility(View.VISIBLE);main.removeCallbacks(hideBanner);
        main.postDelayed(hideBanner,text.length()<=24?1600:3500);
    }
}
