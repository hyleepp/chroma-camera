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
import android.view.inputmethod.*;
import android.widget.*;
import java.util.concurrent.*;

/** Offline proof sheet. CameraActivity relinquishes the camera while this page is visible. */
public final class LookActivity extends Activity {
    static final String EXTRA_RAW="capture_raw";
    private static final int PAPER=CameraStyle.BLACK, INK=CameraStyle.SILVER, MUTED=CameraStyle.MUTE, LINE=CameraStyle.RULE;
    private static final int RED=CameraStyle.INDEX;
    private ProofThumbnails thumbnails;
    private TextView selection,selectionInfo,adjust;
    private final ExecutorService filesWorker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LookLibrary library;
    private SampleProofs proofs;
    private String[] files;
    private int scene;
    private String selected;
    private boolean managing,live,compare,started,pendingFile,ready;
    private Bitmap original,graded;
    private ImageView photo;
    private TextView notice,apply,manage,compareButton,restore,add,count;
    private final TextView[] tabs=new TextView[SampleProofs.SCENES.length];
    private GridView list;
    private int tileHeight;
    private BaseAdapter rows;
    private final Runnable loadingNotice=()->{if(!ready && started)note("正在试片…");};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        prefs=getSharedPreferences("camera",MODE_PRIVATE);library=new LookLibrary(this,prefs);proofs=new SampleProofs(getAssets(),library);
        thumbnails=new ProofThumbnails(this,library);
        selected=prefs.getString("lut","");live=prefs.getBoolean("live_preview",true);
        if(saved!=null){
            selected=saved.getString("look",selected);scene=saved.getInt("scene");managing=saved.getBoolean("manage");
            compare=saved.getBoolean("compare");live=saved.getBoolean("live",live);
        }
        getWindow().setDecorFitsSystemWindows(false);
        build();refreshList();revealSelected();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putString("look",selected);state.putInt("scene",scene);
        state.putBoolean("manage",managing);state.putBoolean("compare",compare);state.putBoolean("live",live);
    }
    @Override protected void onStart(){super.onStart();started=true;rows.notifyDataSetChanged();requestProof();}
    @Override protected void onStop(){started=false;main.removeCallbacks(loadingNotice);proofs.cancel();thumbnails.pause();super.onStop();}
    @Override protected void onDestroy(){proofs.close();thumbnails.close();filesWorker.shutdown();super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        int first=list.getFirstVisiblePosition(),top=list.getChildCount()==0?0:list.getChildAt(0).getTop();
        int index=selectionPosition();
        boolean visible=index>=first && index<=list.getLastVisiblePosition();
        build();refreshList();
        if(visible)revealSelected();else list.setSelectionFromTop(first,top);
        if(started)requestProof();
    }

    private void build(){
        LinearLayout root=paper();
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets safe=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return in;
        });
        boolean wide=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout bar=horizontal();bar.setPadding(dp(2),0,dp(16),0);root.addView(bar,-1,dp(wide?50:60));
        ImageButton back=icon(CameraGlyph.Symbol.BACK,"返回取景",INK);
        back.setOnClickListener(v->finish());bar.addView(back,dp(48),dp(48));
        TextView title=heading("滤镜库");
        Drawable iris=getDrawable(R.drawable.chroma_header);iris.setBounds(0,0,dp(29),dp(29));
        title.setCompoundDrawables(iris,null,null,null);title.setCompoundDrawablePadding(dp(8));
        bar.addView(title,-2,-1);
        count=label("",13,MUTED);count.setTypeface(getResources().getFont(R.font.lens_scale));
        count.setPadding(dp(9),dp(2),0,0);fill(bar,count);
        add=button("导入",false);
        CameraStyle.left(add,CameraGlyph.Symbol.ADD,18,4,INK);
        add.setBackground(CameraStyle.outline(add,6));add.setPadding(dp(12),0,dp(12),0);
        add.setContentDescription("导入 XMP 或 CUBE 文件");
        add.setOnClickListener(v->pickCube());bar.addView(add,-2,dp(48));
        LinearLayout body=wide?horizontal():column();
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout proof=column(),collection=column();
        if(wide){
            body.addView(proof,new LinearLayout.LayoutParams(0,-1,1.12f));
            View rule=new View(this);rule.setBackgroundColor(LINE);body.addView(rule,1,-1);
            body.addView(collection,new LinearLayout.LayoutParams(0,-1,1));
        }else{
            body.addView(proof,new LinearLayout.LayoutParams(-1,0,1.05f));
            body.addView(collection,new LinearLayout.LayoutParams(-1,0,1));
        }
        FrameLayout mat=new FrameLayout(this);mat.setBackgroundColor(PAPER);
        proof.addView(mat,new LinearLayout.LayoutParams(-1,0,1));
        photo=new ImageView(this);photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        photo.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        int pad=dp(16);photo.setPadding(pad,dp(4),pad,0);mat.addView(photo,new FrameLayout.LayoutParams(-1,-1));
        notice=label("",14,INK);notice.setPadding(dp(10),dp(5),dp(10),dp(5));
        notice.setBackground(shape(0xed17191c,4));notice.setVisibility(View.GONE);
        mat.addView(notice,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        LinearLayout selectors=horizontal();selectors.setPadding(dp(8),0,dp(16),0);proof.addView(selectors,-1,dp(48));
        for(int i=0;i<tabs.length;i++){
            final int slot=i;tabs[i]=button(SampleProofs.SCENES[i],false);
            tabs[i].setPadding(0,0,0,0);tabs[i].setContentDescription(SampleProofs.SCENES[i]+"样片");
            tabs[i].setOnClickListener(v->{if(scene!=slot){scene=slot;compare=false;rows.notifyDataSetChanged();requestProof();}});fill(selectors,tabs[i]);
        }
        compareButton=button("看原图",false);
        compareButton.setBackground(CameraStyle.outline(compareButton,7));compareButton.setPadding(dp(10),0,dp(10),0);
        CameraStyle.compare(compareButton,false);compareButton.setTextSize(13);
        compareButton.setContentDescription("对比原图");compareButton.setOnClickListener(v->{compare=!compare;showPhoto();});
        selectors.addView(compareButton,-2,dp(48));line(proof);
        LinearLayout shelf=horizontal();shelf.setPadding(dp(16),0,dp(5),0);collection.addView(shelf,-1,dp(wide?52:60));
        LinearLayout names=column();names.setGravity(Gravity.CENTER_VERTICAL);fill(shelf,names);
        selection=label("",17,INK);selection.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        selection.setTypeface(Typeface.create(getResources().getFont(R.font.interface_text),550,false));
        selection.setIncludeFontPadding(false);
        selectionInfo=label("",11,MUTED);selectionInfo.setLetterSpacing(.06f);selectionInfo.setIncludeFontPadding(false);
        names.addView(selection,-1,dp(24));names.addView(selectionInfo,-1,dp(18));
        adjust=button("调整",false);adjust.setTextSize(13);
        CameraStyle.left(adjust,CameraGlyph.Symbol.SETTINGS,17,5,INK);
        adjust.setBackground(CameraStyle.outline(adjust,7));adjust.setPadding(dp(11),0,dp(11),0);
        adjust.setOnClickListener(v->{
            if(!pendingFile && selected.endsWith(".xmp"))startActivityForResult(new Intent(this,XmpEditorActivity.class)
                    .putExtra("look",selected).putExtra("scene",scene),2);
        });
        shelf.addView(adjust,-2,dp(48));
        manage=button("管理",false);manage.setTextSize(13);
        manage.setOnClickListener(v->{
            managing=!managing;updateListActions();rows.notifyDataSetChanged();revealSelected();
        });
        shelf.addView(manage,-2,dp(48));
        list=new GridView(this){
            @Override protected void onMeasure(int width,int height){
                int available=MeasureSpec.getSize(height)-dp(11);
                tileHeight=available>=dp(164)?Math.min(dp(110),available/2):dp(104);
                super.onMeasure(width,height);
            }
        };
        list.setSelector(android.R.color.transparent);
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);list.setHorizontalSpacing(dp(6));list.setVerticalSpacing(dp(3));
        list.setPadding(dp(12),0,dp(12),dp(8));list.setClipToPadding(true);
        list.setVerticalScrollBarEnabled(false);
        list.setRecyclerListener(v->{if(v instanceof LookItem)((LookItem)v).proof.release();});
        rows=new BaseAdapter(){
            public int getCount(){return files==null?1:files.length+1;}
            public String getItem(int i){return i==0?"":files[i-1];}
            public long getItemId(int i){return i;}
            public int getViewTypeCount(){return 2;}
            public int getItemViewType(int i){return managing?1:0;}
            public View getView(int i,View old,ViewGroup parent){
                LookItem tile=old==null?new LookItem(managing):(LookItem)old;
                tile.bind(getItem(i));return tile;
            }
        };
        list.setAdapter(rows);collection.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        restore=button("恢复示例预设",false);
        restore.setOnClickListener(v->{
            library.restoreExamples();refreshList();revealSelected();
        });
        collection.addView(restore,-1,dp(48));
        line(root);LinearLayout foot=horizontal();foot.setBackgroundColor(CameraStyle.BLACK_KEY);foot.setPadding(dp(16),0,dp(16),0);root.addView(foot,-1,dp(64));
        Switch preview=new Switch(this);preview.setText("取景实时预览");preview.setTextSize(14);preview.setTextColor(INK);
        CameraStyle.toggle(preview,true);preview.setChecked(live);preview.setOnCheckedChangeListener((v,on)->live=on);
        preview.setSwitchPadding(dp(10));preview.setPadding(0,0,0,0);preview.setSingleLine();
        preview.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        preview.setHorizontallyScrolling(false);foot.addView(preview,-2,dp(48));fill(foot,new View(this));

        apply=button("用于拍摄",true);apply.setMinWidth(dp(110));apply.setLetterSpacing(.045f);
        CameraStyle.left(apply,CameraGlyph.Symbol.CAMERA,19,8,CameraStyle.BLACK_KEY);
        apply.setOnClickListener(v->{
            if(!ready||pendingFile)return;
            prefs.edit().putBoolean("live_preview",live).apply();
            setResult(RESULT_OK,new Intent().putExtra("look",selected));finish();
        });foot.addView(apply,-2,dp(48));setContentView(root);
    }

    private void refreshList(){
        files=library.sorted();
        if(!selected.isEmpty()){
            boolean exists=false;for(String id:files)if(selected.equals(id)){exists=true;break;}
            if(!exists)selected="";
        }
        if(files.length==0)managing=false;
        updateListActions();rows.notifyDataSetChanged();
    }
    private void updateListActions(){
        count.setText(files.length==0?"":String.format(java.util.Locale.ROOT,"%02d",files.length));
        manage.setVisibility(files.length==0?View.GONE:View.VISIBLE);manage.setText(managing?"完成":"管理");
        manage.setSelected(managing);manage.setTextColor(managing?RED:INK);
        CameraStyle.left(manage,managing?CameraGlyph.Symbol.CHECK:CameraGlyph.Symbol.GRID,15,6,managing?RED:INK);
        int width=getResources().getConfiguration().screenWidthDp;
        if(getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE)
            width=Math.round(width/2.12f);
        int columns=Math.min(6,Math.max(2,(width-18)/96));
        list.setNumColumns(managing?1:columns);
        updateSelection();
        restore.setVisibility((managing||files.length==0)&&library.missingExamples()?View.VISIBLE:View.GONE);
        restore.setEnabled(!pendingFile);
        add.setEnabled(!pendingFile);list.setEnabled(!pendingFile);manage.setEnabled(!pendingFile);updateApply();
    }
    private void updateSelection(){
        String display=selected.isEmpty()?"原色":library.name(selected);
        boolean xmp=selected.endsWith(".xmp");
        int edge=prefs.getInt("edge."+selected,-1);
        String pipeline=getIntent().getBooleanExtra(EXTRA_RAW,false)?"RAW 显影":"JPEG 调色";
        String detail=selected.isEmpty()?"相机原始色彩":xmp?"XMP  ·  "+pipeline+(library.edited(selected)?"  ·  已调整":""):
                edge<0?"CUBE":edge==0?"1D CUBE":"3D CUBE  ·  "+edge+"³";
        selection.setText(managing?"管理滤镜":display);
        selectionInfo.setText(managing?"重命名或删除预设":(library.example(selected)?"示例  ·  ":"")+detail);
        adjust.setVisibility(!managing&&xmp?View.VISIBLE:View.GONE);
        adjust.setEnabled(!pendingFile);adjust.setContentDescription("调整 "+display);
    }
    private int selectionPosition(){
        if(files!=null && !selected.isEmpty())
            for(int i=0;i<files.length;i++)if(files[i].equals(selected))return i+1;
        return 0;
    }
    private void revealSelected(){
        list.setSelection(selectionPosition());
    }
    private void select(String id){
        if(pendingFile || managing)return;
        if(!selected.equals(id)){
            selected=id;compare=false;updateSelection();rows.notifyDataSetChanged();requestProof();
        }else if(compare&&ready){compare=false;showPhoto();}
        else if(id.endsWith(".xmp"))presetInfo(id);
    }
    private void updateApply(){apply.setEnabled(ready&&!pendingFile);apply.setAlpha(apply.isEnabled()?1f:.45f);}
    private void note(String message){notice.setText(message);notice.setVisibility(View.VISIBLE);}
    private void requestProof(){
        if(!started)return;
        ready=false;updateApply();compareButton.setEnabled(false);compareButton.setAlpha(.45f);
        main.removeCallbacks(loadingNotice);main.postDelayed(loadingNotice,130);
        for(int i=0;i<tabs.length;i++)CameraStyle.tab(tabs[i],scene==i);
        proofs.show(scene,selected,(base,look,error)->{
            main.removeCallbacks(loadingNotice);
            if(error!=null){photo.setImageDrawable(null);note("试片失败 · "+error);return;}
            ready=true;original=base;graded=look;showPhoto();notice.setVisibility(View.GONE);updateApply();
        });
    }
    private void showPhoto(){
        boolean hasLook=!selected.isEmpty();
        photo.setImageBitmap(hasLook && !compare?graded:original);
        photo.setContentDescription(SampleProofs.SCENES[scene]+" · "+(hasLook&&!compare?library.name(selected):"原色"));
        compareButton.setText(compare && hasLook?"看效果":"看原图");
        CameraStyle.compare(compareButton,hasLook&&compare);
        compareButton.setContentDescription(compare&&hasLook?"查看滤镜效果":"对比原图");
        compareButton.setStateDescription(compare && hasLook?"原图":"试片");
        compareButton.setEnabled(ready&&hasLook);compareButton.setAlpha(compareButton.isEnabled()?1f:.45f);
    }
    private void pickCube(){
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{startActivityForResult(picker,1);}catch(ActivityNotFoundException e){toast("系统没有可用的文件选择器");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==2){
            if(result==RESULT_OK && data!=null){
                selected=data.getStringExtra("look");compare=false;
                scene=data.getIntExtra("scene",scene);
                proofs.close();proofs=new SampleProofs(getAssets(),library);
                refreshList();revealSelected();if(started)requestProof();
            }
            return;
        }
        if(code!=1||result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();pendingFile=true;updateListActions();note("正在导入…");
        filesWorker.execute(()->{
            String imported=null,error=null;
            try{
                LookImport look=LookImport.copy(this,uri,false);library.remember(look.id,look.name,look.table);imported=look.id;
            }catch(Exception|OutOfMemoryError e){error=CameraEngine.reason(e);}
            String id=imported,why=error;
            main.post(()->{
                if(isFinishing()||isDestroyed())return;
                pendingFile=false;if(why!=null)toast("导入失败 · "+why);else{selected=id;compare=false;}
                refreshList();revealSelected();requestProof();if(why==null && id.endsWith(".xmp"))presetInfo(id);
            });
        });
    }
    private void presetInfo(String id){
        String omitted=prefs.getString("xmpInfo."+id,"");
        new AlertDialog.Builder(this).setTitle(library.name(id)).setMessage("选择预设会保留拍摄页的保存格式。取景和 JPEG 模式使用 33³ LUT。选择 JPEG + RAW 后，应用会保留 DNG，先将各镜头的 RAW 转到统一色彩空间，再用 65³ LUT 显影。"
            +(omitted.isEmpty()?"":"\n\n"+omitted)).setPositiveButton("好",null).show();
    }
    private void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    /** The same proof image is reused in the contact sheet and the full-width management rows. */
    private final class LookItem extends LinearLayout {
        final ProofThumbnails.Tile proof=thumbnails.new Tile(LookActivity.this);
        final TextView title;
        final ImageButton edit,trash;
        final ImageView tick;
        final GradientDrawable border=shape(Color.TRANSPARENT,9);
        final boolean row;
        LookItem(boolean row){
            super(LookActivity.this);this.row=row;
            setOrientation(row?HORIZONTAL:VERTICAL);setGravity(Gravity.CENTER);
            setLayoutParams(new AbsListView.LayoutParams(-1,row?dp(62):tileHeight));
            setBackground(row?null:CameraStyle.quiet(this,true));setPadding(0,0,0,0);
            FrameLayout mount=new FrameLayout(getContext());
            mount.setBackground(border);
            if(row)addView(mount,dp(77),dp(54));
            else addView(mount,new LinearLayout.LayoutParams(-1,0,1));
            FrameLayout.LayoutParams frame=new FrameLayout.LayoutParams(-1,-1);
            frame.setMargins(dp(4),dp(4),dp(4),dp(4));mount.addView(proof,frame);
            tick=new ImageView(getContext());
            tick.setImageDrawable(new CameraGlyph(getContext(),CameraGlyph.Symbol.CHECK,14,CameraStyle.BLACK_KEY));
            tick.setBackground(shape(INK,12));tick.setScaleType(ImageView.ScaleType.CENTER);
            FrameLayout.LayoutParams corner=new FrameLayout.LayoutParams(dp(19),dp(19),Gravity.END|Gravity.TOP);
            corner.setMargins(0,dp(9),dp(9),0);mount.addView(tick,corner);
            title=label("",row?15:12,INK);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            title.setPadding(dp(row?10:3),0,dp(3),0);title.setIncludeFontPadding(false);
            if(row){
                fill(this,title);
                edit=icon(CameraGlyph.Symbol.PENCIL,"",INK);trash=icon(CameraGlyph.Symbol.TRASH,"",RED);
                addView(edit,dp(48),dp(48));addView(trash,dp(48),dp(48));
            }else{
                edit=trash=null;
                title.setGravity(Gravity.CENTER);addView(title,-1,dp(25));
                setPadding(0,0,0,dp(3));
                title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
        }
        void bind(String id){
            boolean original=id.isEmpty(),on=selected.equals(id);
            String display=original?"原色":library.name(id);
            if(!row)getLayoutParams().height=tileHeight;
            title.setText(display);title.setTextColor(on?INK:MUTED);
            proof.bind(scene,id);
            border.setStroke(dp(2),on?RED:Color.TRANSPARENT);
            tick.setVisibility(on&&!row?VISIBLE:GONE);
            setSelected(on);setStateDescription(on?"已选用":null);
            if(row){
                edit.setVisibility(original?GONE:VISIBLE);trash.setVisibility(edit.getVisibility());
                edit.setContentDescription("重命名 "+display);trash.setContentDescription("删除 "+display);
                edit.setOnClickListener(v->rename(id));trash.setOnClickListener(v->confirmDelete(id));
            }else{
                setFocusable(true);setContentDescription(display);
                setOnClickListener(v->select(id));
            }
        }
    }

    private void confirmDelete(String id){
        if(pendingFile)return;
        String display=library.name(id);
        LinearLayout form=form("删除滤镜？");
        TextView message=label("",16,INK);message.setSingleLine(false);
        String consequence=library.example(id)?"可恢复示例原版，自定义调整和名称会清除。":"原始文件会保留。";
        message.setText("从 "+getString(R.string.app_name)+" 移除「"+display+"」。"+(id.equals(prefs.getString("lut",""))?"删除后将切回原色。":"")+consequence);
        message.setEllipsize(null);message.setLineSpacing(dp(2),1);
        ScrollView body=new ScrollView(LookActivity.this);body.addView(message);form.addView(body,new LinearLayout.LayoutParams(-1,-2,1));
        LinearLayout actions=formActions(form);
        TextView cancel=button("取消",false),remove=button("确认删除",true);
        remove.setTextColor(Color.WHITE);remove.setBackground(ripple(0xffb43a2d,8));actions.addView(cancel,-2,dp(48));actions.addView(remove,-2,dp(48));
        AlertDialog dialog=new AlertDialog.Builder(this).setView(form).create();
        cancel.setOnClickListener(v->dialog.dismiss());
        remove.setOnClickListener(v->{
            dialog.dismiss();
            // One private directory entry. Complete before Back can resume the camera with the old table.
            if(!library.remove(id)){toast("删除失败，滤镜仍在库中");return;}
            if(selected.equals(id)){selected="";compare=false;}
            refreshList();requestProof();
        });
        dialog.show();
    }

    private void rename(String id){
        if(pendingFile)return;
        LinearLayout form=form("重命名滤镜");
        EditText input=new EditText(LookActivity.this);
        input.setSingleLine();input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setTextSize(18);input.setTextColor(INK);input.setTypeface(getResources().getFont(R.font.interface_text));
        input.setBackgroundTintList(ColorStateList.valueOf(MUTED));
        input.setContentDescription("滤镜名称");input.setHint("滤镜名称");input.setSelectAllOnFocus(true);
        input.setText(library.name(id));form.addView(input,-1,dp(52));
        LinearLayout actions=formActions(form);
        TextView cancel=button("取消",false),save=button("保存",true);
        actions.addView(cancel,-2,dp(48));actions.addView(save,-2,dp(48));
        AlertDialog dialog=new AlertDialog.Builder(this).setView(form).create();
        Window w=dialog.getWindow();
        if(w!=null)w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        cancel.setOnClickListener(v->dialog.dismiss());
        Runnable validate=()->{boolean valid=!clean(input).isEmpty();save.setEnabled(valid);save.setAlpha(valid?1f:.45f);};
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){validate.run();}
            public void afterTextChanged(Editable s){}
        });
        validate.run();save.setOnClickListener(v->{
            String value=clean(input);if(value.isEmpty())return;
            prefs.edit().putString("alias."+id,value).apply();dialog.dismiss();refreshList();if(ready)showPhoto();
        });
        input.setOnEditorActionListener((v,action,e)->{
            if(action!=EditorInfo.IME_ACTION_DONE)return false;
            if(save.isEnabled())save.performClick();return true;
        });
        input.requestFocus();dialog.show();
        input.post(()->{input.requestFocus();input.selectAll();
            getSystemService(InputMethodManager.class).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);});
    }

    private LinearLayout form(String title){
        LinearLayout page=column();page.setBackgroundColor(CameraStyle.GRAPHITE);page.setPadding(dp(22),dp(8),dp(22),dp(16));page.addView(heading(title),-1,dp(62));return page;
    }
    private LinearLayout formActions(LinearLayout page){
        LinearLayout actions=horizontal();actions.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        actions.setPadding(0,dp(16),0,0);page.addView(actions,-1,-2);return actions;
    }
    private static String clean(EditText name){return name.getText().toString().replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$","");}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout v=new LinearLayout(LookActivity.this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout paper(){LinearLayout v=column();v.setBackgroundColor(PAPER);return v;}
    private LinearLayout horizontal(){LinearLayout v=new LinearLayout(LookActivity.this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    private void fill(LinearLayout parent,View v){parent.addView(v,new LinearLayout.LayoutParams(0,-1,1));}
    private TextView label(String s,int size,int color){
        TextView v=new TextView(LookActivity.this);v.setText(s);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);
        v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.END);v.setTypeface(getResources().getFont(R.font.interface_text));return v;
    }
    private TextView heading(String title){
        TextView text=label(title,21,INK);text.setLetterSpacing(.03f);text.setTypeface(Typeface.create(getResources().getFont(R.font.interface_text),550,false));return text;
    }
    private View line(LinearLayout parent){View v=new View(LookActivity.this);v.setBackgroundColor(LINE);parent.addView(v,-1,1);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private RippleDrawable ripple(int color,int radius){
        return new RippleDrawable(ColorStateList.valueOf(color==INK||color==RED?0x32ffffff:0x19000000),shape(color,radius),null);
    }
    private TextView button(String text,boolean filled){
        TextView v=label(text,14,filled?CameraStyle.BLACK_KEY:INK);v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);v.setFocusable(true);v.setBackground(filled?CameraStyle.primary(v,2):CameraStyle.quiet(v,true));v.setPadding(dp(14),0,dp(14),0);return v;
    }
    private ImageButton icon(CameraGlyph.Symbol symbol,String desc,int color){
        ImageButton b=new ImageButton(LookActivity.this);b.setImageDrawable(new CameraGlyph(LookActivity.this,symbol,19,color));
        b.setContentDescription(desc);b.setBackground(CameraStyle.quiet(b,true));b.setPadding(0,0,0,0);return b;
    }
}
