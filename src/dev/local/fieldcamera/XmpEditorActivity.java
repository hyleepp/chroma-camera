package dev.local.fieldcamera;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Global Camera Raw adjustments on an isolated working copy. Camera stays paused throughout. */
public final class XmpEditorActivity extends Activity {
    private static final int PAPER=CameraStyle.BLACK,INK=CameraStyle.SILVER,MUTED=CameraStyle.MUTE,LINE=CameraStyle.RULE,RED=CameraStyle.INDEX;
    private static final CameraGlyph.Symbol[] TOOLS={CameraGlyph.Symbol.LIGHT,CameraGlyph.Symbol.COLOR,CameraGlyph.Symbol.CURVES,
            CameraGlyph.Symbol.GRADE,CameraGlyph.Symbol.EFFECTS};
    private static final String[] PANELS={"光线","色彩","曲线","分级","效果"};
    private static final String[] BANDS={"红","橙","黄","绿","青","蓝","紫","洋红"};
    private static final int[] HUES={0xffca4740,0xffe1873a,0xffe3c34c,0xff579861,0xff4ab5b1,0xff547cc6,0xff8464b6,0xffc85b97};
    private static final int[] SPECTRUM={HUES[0],HUES[2],HUES[3],HUES[4],HUES[5],HUES[7],HUES[0]};
    private static final int[] CHANNEL={INK,0xffff7564,0xff72d69f,0xff7fb8ff};
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Deque<XmpPreset> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private LookLibrary library;
    private String id;
    XmpPreset draft;
    private XmpPreset imported,saved,gesture;
    private int panel,scene,band,channel,zone;
    private LinearLayout controls;
    private ScrollView scroll;
    private final TextView[] tabs=new TextView[PANELS.length],scenes=new TextView[SampleProofs.SCENES.length];
    private ImageView photo;
    private ImageButton back;
    private TextView save,inspect,compare,undoButton,redoButton,reset,export,notice,curveHint,remove;
    private Bitmap original,graded;
    private final Bitmap[] samples=new Bitmap[scenes.length],small=new Bitmap[scenes.length];
    private boolean comparing,busy,started,activeRender,needsRender;
    private int request;
    private long nextDrag;
    private final Runnable render=this::startRender;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        id=getIntent().getStringExtra("look");
        if(id==null||!id.endsWith(".xmp")){finish();return;}
        library=new LookLibrary(this,getSharedPreferences("camera",0));
        scene=getIntent().getIntExtra("scene",0);
        if(state!=null){
            scene=state.getInt("scene");panel=state.getInt("panel");channel=state.getInt("channel");
            zone=state.getInt("zone");band=state.getInt("band");
        }
        getWindow().setDecorFitsSystemWindows(false);build();
        worker.execute(()->{
            try{
                XmpPreset initial=library.original(id),current=library.read(id).preset;
                main.post(()->{
                    if(gone())return;
                    imported=initial;saved=current;draft=current.copy();
                    if(state!=null && state.containsKey("parameters")){
                        draft.profile=state.getBoolean("profile",draft.profile!=null)?imported.profile:null;
                        float[] params=state.getFloatArray("parameters");
                        System.arraycopy(params,0,draft.parameters,0,Math.min(params.length,draft.parameters.length));
                        System.arraycopy(state.getFloatArray("finish"),0,draft.finish,0,6);
                        for(int i=0;i<4;i++)draft.setCurve(i,state.getFloatArray("curve"+i));
                    }
                    controls();changed();
                });
            }catch(Exception|OutOfMemoryError e){main.post(()->{if(!gone()){toast("无法打开预设 · "+CameraEngine.reason(e));finish();}});}
        });
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putInt("scene",scene);b.putInt("panel",panel);
        b.putInt("zone",zone);b.putInt("band",band);b.putInt("channel",channel);
        if(draft!=null){
            b.putBoolean("profile",draft.profile!=null);
            b.putFloatArray("parameters",draft.parameters.clone());b.putFloatArray("finish",draft.finish.clone());
            for(int i=0;i<4;i++)b.putFloatArray("curve"+i,draft.knots[i].clone());
        }
    }
    @Override protected void onStart(){super.onStart();started=true;if(draft!=null)queueRender();}
    @Override protected void onStop(){started=false;main.removeCallbacks(render);super.onStop();}
    @Override protected void onDestroy(){main.removeCallbacksAndMessages(null);worker.shutdown();super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(gesture!=null)endGesture();
        build();if(draft!=null){controls();display();updateButtons();}
    }
    private boolean gone(){return isFinishing()||isDestroyed();}
    private void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    @Override public void onBackPressed(){
        if(busy)return;
        if(draft==null||draft.same(saved)){finish();return;}
        new AlertDialog.Builder(this).setTitle("保存对预设的修改？")
                .setNegativeButton("放弃修改",(d,i)->finish()).setNeutralButton("继续编辑",null)
                .setPositiveButton("保存",(d,i)->save()).show();
    }
    private void updateButtons(){
        boolean enabled=!busy&&draft!=null;
        enable(save,enabled&&!draft.same(saved));enable(back,!busy);enable(inspect,enabled);
        enable(undoButton,enabled&&!undo.isEmpty());enable(redoButton,enabled&&!redo.isEmpty());
        enable(reset,enabled);enable(export,enabled);enable(compare,enabled&&graded!=null);
        save.setText(busy?"处理中":"保存");
    }
    private void enable(View v,boolean on){v.setEnabled(on);v.setAlpha(on?1f:.36f);}
    private void inspect(){
        if(imported==null||busy)return;
        String report=imported.source.report(imported);
        LinearLayout body=stack(true);body.setPadding(dp(24),dp(10),dp(22),dp(12));
        String note="只检查导入时的全局参数，不含后续编辑。点曲线、混色与分级彼此独立。";
        TextView summary=label(note,13,MUTED);summary.setSingleLine(false);summary.setEllipsize(null);
        summary.setLineSpacing(dp(3),1);body.addView(summary);
        for(String section:report.split("\n\n")){
            int split=section.indexOf('\n');
            TextView title=label(section.substring(0,split),14,RED);
            title.setPadding(0,dp(16),0,dp(5));body.addView(title);
            TextView lines=label(section.substring(split+1),15,INK);
            lines.setSingleLine(false);lines.setEllipsize(null);lines.setLineSpacing(dp(6),1);
            body.addView(lines);
        }
        ScrollView reportView=new ScrollView(this);reportView.addView(body);
        new AlertDialog.Builder(this).setTitle("XMP 导入诊断").setView(reportView)
            .setNegativeButton("关闭",null).setPositiveButton("复制报告",(d,i)->{
                String text="Chroma "+getString(R.string.app_version)+" · XMP 导入原件\n"+report;
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("XMP 导入诊断",text));
                if(Build.VERSION.SDK_INT<33)toast("已复制 XMP 诊断报告");
            }).show();
    }
    private void save(){
        if(busy||draft==null||draft.same(saved))return;
        busy=true;updateButtons();note("正在生成取景和 RAW 色表…");freeze(true);
        XmpPreset snapshot=draft.copy();
        worker.execute(()->{
            try{
                library.saveEdit(id,imported,snapshot);
                main.post(()->{
                    if(gone())return;
                    setResult(RESULT_OK,new Intent().putExtra("look",id).putExtra("scene",scene));finish();
                });
            }catch(Exception|OutOfMemoryError e){main.post(()->failed(e));}
        });
    }
    private void freeze(boolean on){
        if(on)getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }
    private void failed(Throwable e){
        if(gone())return;
        busy=false;freeze(false);notice.setVisibility(View.GONE);updateButtons();toast("未能保存 · "+CameraEngine.reason(e));queueRender();
    }
    private void export(){
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,library.name(id)+"-Edit.xmp");
        try{startActivityForResult(intent,8);}catch(ActivityNotFoundException e){toast("没有可用的文件选择器");}
    }
    @Override protected void onActivityResult(int code,int result,Intent intent){
        super.onActivityResult(code,result,intent);
        if(code!=8||result!=RESULT_OK||intent==null||intent.getData()==null)return;
        Uri uri=intent.getData();
        if(draft==null){toast("预设仍在加载，请重试");return;}
        busy=true;freeze(true);updateButtons();note("正在导出 XMP…");
        XmpPreset snapshot=draft.copy();
        worker.execute(()->{
            try{
                byte[] bytes=library.export(id,imported,snapshot);
                try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null)throw new IOException("无法写入文件");
                    out.write(bytes);
                }
                main.post(()->{
                    if(gone())return;
                    freeze(false);busy=false;updateButtons();notice.setVisibility(View.GONE);
                    toast("已导出 XMP 副本");queueRender();
                });
            }catch(Exception|OutOfMemoryError e){main.post(()->failed(e));}
        });
    }
    private void reset(){
        new AlertDialog.Builder(this).setTitle("重置调整").setItems(new String[]{"还原到导入版本","撤回这次编辑","清空全部调色参数"},(d,i)->{
            beginGesture();draft=i==0?imported.copy():i==1?saved.copy():draft.neutral();
            controls();endGesture();
        }).setNegativeButton("取消",null).show();
    }
    void beginGesture(){if(gesture==null)gesture=draft.copy();}
    void endGesture(){
        if(gesture!=null && !gesture.same(draft)){
            if(undo.size()>=50)undo.removeFirst();
            undo.addLast(gesture);redo.clear();
        }
        gesture=null;changed();
    }
    private void history(Deque<XmpPreset> from,Deque<XmpPreset> to){
        if(from.isEmpty())return;
        to.addLast(draft);draft=from.removeLast();controls();changed();
    }
    void changed(){comparing=false;display();updateButtons();queueRender();}
    private void note(String s){notice.setText(s);notice.setVisibility(View.VISIBLE);}
    private void display(){
        photo.setImageBitmap(comparing?original:graded);
        compare.setText(comparing?"看效果":"看原图");CameraStyle.compare(compare,comparing);
        photo.setContentDescription(SampleProofs.SCENES[scene]+" · "+(comparing?"原色":library.name(id)));
        if(graded!=null&&!busy)notice.setVisibility(View.GONE);
    }
    // Keep only a running frame and the most recent request, even on long continuous gestures.
    private void queueRender(){
        if(!started||busy||gone())return;
        needsRender=true;request++;
        if(!activeRender)scheduleFrame();
    }
    private void scheduleFrame(){
        main.removeCallbacks(render);
        main.postAtTime(render,gesture==null?SystemClock.uptimeMillis():Math.max(nextDrag,SystemClock.uptimeMillis()));
    }
    private void startRender(){
        if(!started||busy||gone()||activeRender||!needsRender)return;
        activeRender=true;needsRender=false;
        int token=request,slot=scene;boolean quick=gesture!=null;
        if(quick)nextDrag=SystemClock.uptimeMillis()+42;
        XmpPreset snapshot=draft.copy();
        worker.execute(()->{
            try{
                if(samples[slot]==null)samples[slot]=SampleProofs.load(getAssets(),slot);
                Bitmap src=samples[slot];
                if(quick&&src.getWidth()>480){
                    if(small[slot]==null)small[slot]=Bitmap.createScaledBitmap(src,480,480*src.getHeight()/src.getWidth(),true);
                    src=small[slot];
                }
                Bitmap out=SampleProofs.grade(src,quick?snapshot.draftPreview():snapshot.preview());
                main.post(()->rendered(token,slot,quick,out,null));
            }catch(Exception|OutOfMemoryError e){main.post(()->rendered(token,slot,quick,null,CameraEngine.reason(e)));}
        });
    }
    private void rendered(int token,int slot,boolean quick,Bitmap bitmap,String error){
        activeRender=false;if(gone()||!started||busy)return;
        if(slot==scene && (token==request || quick&&gesture!=null)){
            if(error!=null)note("试片失败 · "+error);
            else{original=samples[slot];graded=bitmap;display();updateButtons();}
        }
        if(needsRender)scheduleFrame();
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout stack(boolean vertical){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        if(!vertical)v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private TextView label(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setTypeface(getResources().getFont(R.font.interface_text));t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);return t;
    }
    private TextView button(String s,Runnable action){
        TextView b=label(s,14,INK);b.setFocusable(true);b.setGravity(Gravity.CENTER);
        b.setBackground(CameraStyle.quiet(b,true));b.setPadding(0,0,0,0);
        b.setOnClickListener(v->action.run());return b;
    }
    private GradientDrawable block(int ink,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(ink);d.setCornerRadius(dp(radius));return d;
    }
    private void fill(LinearLayout row,View view){row.addView(view,new LinearLayout.LayoutParams(0,-1,1));}
    private void line(LinearLayout parent){View l=new View(this);l.setBackgroundColor(LINE);parent.addView(l,-1,1);}
    private void build(){
        boolean wide=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root=stack(true);root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets safe=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return in;
        });
        LinearLayout top=stack(false);top.setPadding(dp(2),0,dp(16),0);root.addView(top,-1,dp(wide?50:60));
        back=new ImageButton(this);back.setContentDescription("返回滤镜库");
        back.setImageDrawable(new CameraGlyph(this,CameraGlyph.Symbol.BACK,22,INK));back.setBackground(CameraStyle.quiet(back,true));back.setPadding(0,0,0,0);
        back.setOnClickListener(v->onBackPressed());top.addView(back,dp(48),-1);
        LinearLayout heading=stack(true);heading.setGravity(Gravity.CENTER_VERTICAL);heading.setPadding(0,0,dp(8),0);
        TextView mark=label("XMP",11,MUTED);mark.setTypeface(getResources().getFont(R.font.lens_scale));
        Drawable iris=getDrawable(R.drawable.chroma_header);iris.setBounds(0,0,dp(18),dp(18));
        mark.setCompoundDrawables(iris,null,null,null);mark.setCompoundDrawablePadding(dp(5));
        mark.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);mark.setLetterSpacing(.14f);heading.addView(mark);
        TextView name=label(library.name(id),19,INK);name.setTypeface(android.graphics.Typeface.create(getResources().getFont(R.font.interface_text),550,false));
        name.setAutoSizeTextTypeUniformWithConfiguration(15,19,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        name.setHorizontallyScrolling(false);
        heading.addView(name,-1,-2);fill(top,heading);
        inspect=button("诊断",this::inspect);inspect.setTextSize(13);
        CameraStyle.left(inspect,CameraGlyph.Symbol.DIAGNOSIS,17,5,INK);inspect.setPadding(dp(6),0,dp(7),0);
        top.addView(inspect,dp(66),dp(48));
        save=button("保存",this::save);save.setBackground(CameraStyle.primary(save,5));save.setTextColor(CameraStyle.BLACK_KEY);
        CameraStyle.left(save,CameraGlyph.Symbol.CHECK,16,5,CameraStyle.BLACK_KEY);save.setPadding(dp(10),0,dp(9),0);
        save.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        save.setHorizontallyScrolling(false);top.addView(save,dp(74),dp(48));
        LinearLayout body=stack(!wide),proof=stack(true),side=stack(true);
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        if(wide){
            body.addView(proof,new LinearLayout.LayoutParams(0,-1,1.06f));
            body.addView(side,new LinearLayout.LayoutParams(0,-1,1));
        }else{
            body.addView(proof,new LinearLayout.LayoutParams(-1,0,.96f));
            body.addView(side,new LinearLayout.LayoutParams(-1,0,1.1f));
        }
        FrameLayout mat=new FrameLayout(this);proof.addView(mat,new LinearLayout.LayoutParams(-1,0,1));
        photo=new ImageView(this);photo.setScaleType(ImageView.ScaleType.FIT_CENTER);photo.setPadding(dp(16),dp(4),dp(16),0);
        mat.addView(photo,-1,-1);
        notice=label("正在生成试片…",14,INK);notice.setBackground(block(0xd5222222,5));
        notice.setPadding(dp(12),dp(7),dp(12),dp(7));mat.addView(notice,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        LinearLayout samplesBar=stack(false);samplesBar.setPadding(dp(8),0,dp(16),0);proof.addView(samplesBar,-1,dp(48));
        for(int i=0;i<scenes.length;i++){
            final int n=i;TextView b=button(SampleProofs.SCENES[i],()->{
                if(scene==n||draft==null)return;
                CameraStyle.tab(scenes[scene],false);scene=n;CameraStyle.tab(scenes[n],true);
                original=graded=null;note("正在生成试片…");changed();
            });
            b.setContentDescription(SampleProofs.SCENES[i]+"样片");CameraStyle.tab(b,i==scene);
            b.setPadding(0,0,0,0);
            scenes[i]=b;fill(samplesBar,b);
        }
        compare=button("看原图",()->{comparing=!comparing;display();});
        compare.setBackground(CameraStyle.outline(compare,7));compare.setPadding(dp(10),0,dp(10),0);
        CameraStyle.compare(compare,false);compare.setTextSize(13);samplesBar.addView(compare,-2,-1);
        line(side);
        LinearLayout nav=stack(false);nav.setBackgroundColor(CameraStyle.BLACK_KEY);side.addView(nav,-1,dp(wide?52:56));nav.setPadding(dp(4),0,dp(4),0);
        for(int i=0;i<tabs.length;i++){
            final int n=i;tabs[n]=button(PANELS[n],()->{if(draft!=null){panel=n;controls();}});
            tabs[n].setTextSize(12);tabs[n].setLetterSpacing(.055f);fill(nav,tabs[n]);
        }
        line(side);
        scroll=new ScrollView(this);scroll.setFillViewport(false);
        side.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        controls=stack(true);controls.setPadding(dp(16),dp(4),dp(16),dp(10));scroll.addView(controls);
        line(side);
        LinearLayout foot=stack(false);foot.setBackgroundColor(CameraStyle.BLACK_KEY);foot.setPadding(dp(10),0,dp(16),0);side.addView(foot,-1,dp(56));
        undoButton=button("撤销",()->history(undo,redo));redoButton=button("重做",()->history(redo,undo));
        reset=button("重置",this::reset);export=button("导出 XMP",this::export);
        CameraStyle.above(undoButton,CameraGlyph.Symbol.UNDO,18,2,INK);
        CameraStyle.above(redoButton,CameraGlyph.Symbol.REDO,18,2,INK);
        CameraStyle.above(reset,CameraGlyph.Symbol.RESET,18,2,INK);
        for(TextView v:new TextView[]{undoButton,redoButton,reset}){
            v.setTextSize(11);v.setPadding(0,dp(6),0,dp(3));foot.addView(v,dp(50),dp(48));
        }
        export.setBackground(CameraStyle.outline(export,6));export.setTextSize(13);
        export.setPadding(dp(11),0,dp(11),0);CameraStyle.left(export,CameraGlyph.Symbol.EXPORT,17,6,INK);
        fill(foot,new View(this));foot.addView(export,-2,dp(48));setContentView(root);
        updateButtons();
    }
    private void hint(String message){
        TextView t=label(message,12,MUTED);t.setSingleLine(false);t.setEllipsize(null);t.setLineSpacing(dp(3),1);
        t.setPadding(0,dp(9),0,dp(9));controls.addView(t,-1,-2);
    }
    private void controls(){
        controls.removeAllViews();scroll.scrollTo(0,0);
        for(int i=0;i<tabs.length;i++){
            CameraStyle.tab(tabs[i],panel==i);
            CameraStyle.above(tabs[i],TOOLS[i],20,3,panel==i?RED:MUTED);
            tabs[i].setPadding(0,dp(6),0,dp(4));
        }
        switch(panel){
            case 0:
                slider("曝光",0,-5,5);slider("对比度",1,-100,100);
                slider("高光",2,-100,100);slider("阴影",3,-100,100);
                slider("白色色阶",4,-100,100);slider("黑色色阶",5,-100,100);
                break;
            case 1:
                if(imported.profile!=null){
                    Switch profile=new Switch(this);CameraStyle.toggle(profile,true);
                    profile.setText("内嵌色表  ·  "+imported.profile.edge+"³ sRGB");
                    profile.setTextSize(14);profile.setTextColor(INK);profile.setChecked(draft.profile!=null);
                    profile.setOnCheckedChangeListener((v,on)->{
                        beginGesture();draft.profile=on?imported.profile:null;endGesture();
                    });
                    controls.addView(profile,-1,dp(48));line(controls);
                }
                slider("自然饱和度",7,-100,100);slider("饱和度",6,-100,100);
                line(controls);
                swatches();int hue=HUES[band];
                slider("色相",8+band,-100,100,HUES[(band+7)%8],hue,HUES[(band+1)%8]);
                slider("饱和度",16+band,-100,100,0xffb6b5b1,hue);
                slider("明亮度",24+band,-100,100,0xff2e3031,hue,0xffece9e0);
                break;
            case 2:
                choices(new String[]{"RGB","红","绿","蓝"},channel,true);
                if(channel==0)slider("曲线饱和度",XmpPreset.REFINE,0,100);
                ToneCurveView curve=new ToneCurveView(this,channel,CHANNEL[channel]);
                controls.addView(curve,-1,dp(178));
                LinearLayout row=stack(false);controls.addView(row,-1,dp(46));
                curveHint=label("",12,MUTED);fill(row,curveHint);
                remove=button("删点",curve::removePoint);row.addView(remove,dp(52),-1);
                curveStatus("原件 · "+imported.source.curveStatus(imported,channel),false);
                row.addView(button("线性",()->{
                    beginGesture();draft.setCurve(channel,new float[]{0,0,255,255});controls();endGesture();
                }),dp(52),-1);
                if(channel==0)hint("0 只调明暗，100 保留综合曲线带来的全部色彩变化。");
                break;
            case 3:
                choices(new String[]{"阴影","中间调","高光","全局"},zone,false);
                slider("色相",32+3*zone,0,360,SPECTRUM);
                slider("饱和度",33+3*zone,0,100);
                slider("明亮度",34+3*zone,-100,100);
                line(controls);slider("混合",45,0,100);slider("平衡",44,-100,100);
                break;
            case 4:
                slider("暗角",46,-100,100);slider("中点",47,0,100);slider("羽化",48,0,100);
                line(controls);slider("颗粒",49,0,100);slider("大小",50,0,100);slider("粗糙度",51,0,100);
                hint("暗角和颗粒可在样片上预览。拍摄时仅应用于从 RAW 显影的 JPEG。");
                if(draft.summary().contains("未应用"))hint(draft.summary().substring(draft.summary().indexOf("未应用")));
                break;
        }
    }
    void curveStatus(String hint,boolean canRemove){curveHint.setText(hint);enable(remove,canRemove);}
    private void choices(String[] labels,int active,boolean color){
        LinearLayout row=stack(false);controls.addView(row,-1,dp(48));
        row.setBackground(new InsetDrawable(block(CameraStyle.GRAPHITE,8),0,dp(2),0,dp(2)));
        row.setPadding(dp(2),0,dp(2),0);
        for(int i=0;i<labels.length;i++){
            final int n=i;
            TextView b=button(labels[i],()->{if(color)channel=n;else zone=n;controls();});
            b.setSelected(i==active);
            b.setTextColor(i==active?(color?CHANNEL[i]:RED):MUTED);
            b.setBackground(CameraStyle.segment(b));b.setPadding(0,0,0,0);
            if(color&&i>0){
                GradientDrawable dot=block(CHANNEL[i],4);dot.setShape(GradientDrawable.OVAL);
                dot.setBounds(0,0,dp(8),dp(8));b.setCompoundDrawables(dot,null,null,null);
                b.setCompoundDrawablePadding(dp(6));
                b.addOnLayoutChangeListener((v,l,t,r,bottom,ol,ot,or,ob)->{
                    int margin=Math.max(0,(r-l-dp(14)-(int)Math.ceil(b.getPaint().measureText(labels[n])))/2);
                    if(b.getPaddingLeft()!=margin)b.setPadding(margin,0,margin,0);
                });
            }
            fill(row,b);
        }
    }
    private void swatches(){
        LinearLayout row=stack(false);controls.addView(row,-1,dp(46));
        for(int i=0;i<8;i++){
            final int n=i;
            ImageButton b=new ImageButton(this);b.setContentDescription(BANDS[i]+"色通道");
            b.setSelected(i==band);b.setBackground(CameraStyle.quiet(b,true));b.setPadding(0,0,0,0);
            b.setOnClickListener(v->{band=n;controls();});
            GradientDrawable patch=block(HUES[i],22),ring=block(Color.TRANSPARENT,22);
            patch.setShape(GradientDrawable.OVAL);ring.setShape(GradientDrawable.OVAL);
            ring.setSize(dp(30),dp(30));if(i==band)ring.setStroke(dp(2),HUES[i]);
            LayerDrawable swatch=new LayerDrawable(new Drawable[]{ring,patch});
            swatch.setLayerInset(1,dp(4),dp(4),dp(4),dp(4));b.setImageDrawable(swatch);fill(row,b);
        }
    }
    private void slider(String label,int key,int min,int max,int...colors){
        int scale=key==0?20:1;
        String title=(key>=8&&key<32?BANDS[band]+"色":"")+label;
        LinearLayout row=stack(false);controls.addView(row,-1,dp(48));
        TextView caption=label(label,14,INK);caption.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        row.addView(caption,dp(74),-1);
        GradeSlider slider=new GradeSlider(this,(max-min)*scale,-min*scale,colors);
        slider.setContentDescription(title);
        slider.setProgress(Math.round((draft.value(key)-min)*scale));fill(row,slider);
        TextView number=button("",()->enterValue(title,key,min,max));
        number.setContentDescription("输入"+title);number.setTypeface(getResources().getFont(R.font.lens_scale));
        number.setGravity(Gravity.CENTER);number.setFontFeatureSettings("tnum");
        number.setBackground(CameraStyle.outline(number,10));number.setPadding(dp(2),0,dp(2),0);
        number.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        number.setHorizontallyScrolling(false);
        row.addView(number,dp(49),-1);
        Runnable refresh=()->{
            float n=draft.value(key);
            String text=key==0?String.format(Locale.ROOT,"%+.2f",n):Math.round(n)==n?Integer.toString((int)n):Float.toString(n);
            if(key!=0 && min<0 && n>0)text="+"+text;
            number.setText(text);slider.setStateDescription(text);
            number.setSelected(n!=imported.value(key));number.setTextColor(n==imported.value(key)?INK:RED);
        };
        refresh.run();
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar b){beginGesture();}
            public void onStopTrackingTouch(SeekBar b){endGesture();}
            public void onProgressChanged(SeekBar b,int value,boolean user){
                if(!user)return;
                boolean single=gesture==null;if(single)beginGesture();
                draft.set(key,(value+min*scale)/(float)scale);refresh.run();
                if(single)endGesture();else changed();
            }
        });
    }
    private void enterValue(String title,int key,int min,int max){
        EditText input=new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_SIGNED|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setText(Float.toString(draft.value(key)));input.setSelectAllOnFocus(true);
        input.setContentDescription(title+"数值");
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title+"   "+min+" ~ "+max).setView(input)
            .setNegativeButton("取消",null).setPositiveButton("确定",null)
            .setNeutralButton("导入值",(d,i)->setValue(key,imported.value(key))).create();
        dialog.show();input.requestFocus();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                float n=Float.parseFloat(input.getText().toString().trim().replace(',','.'));
                if(Float.isFinite(n)&&n>=min&&n<=max){dialog.dismiss();setValue(key,n==0?0:n);return;}
            }catch(NumberFormatException ignored){}
            input.setError("请输入 "+min+" 到 "+max+" 之间的数值");
        });
    }
    private void setValue(int key,float n){
        int y=scroll.getScrollY();beginGesture();draft.set(key,n);controls();endGesture();
        scroll.post(()->scroll.scrollTo(0,y));
    }
}
