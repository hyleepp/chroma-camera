package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** A snap-to-center proof strip, sharing one ungraded image across the visible tiles. */
final class LookStrip extends LinearLayout {
    private static final int SIDE=LookSampler.SIDE;
    private static final int WHITE=0xfffaf9f6, RED=CameraStyle.INDEX;
    private final LookLibrary library;
    private final Consumer<String> choose;
    private final TextView title,detail,manage,close;
    private final Rail rail;
    private final LinearLayout row;
    private final int step;
    private final ArrayList<Tile> tiles=new ArrayList<>();
    private final Runnable sample=this::sample;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HandlerThread thread=new HandlerThread("Look thumbnails",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final android.util.LruCache<String,Cube> previews=new android.util.LruCache<>(20);
    private final Set<String> broken=new HashSet<>();
    private Handler worker;
    private int selected,interval,attitude;
    private volatile int generation;
    private boolean busy;
    private SurfaceView source;


    LookStrip(Context context,LookLibrary library,Consumer<String> choose,Runnable openLibrary,Runnable done){
        super(context);
        this.library=library;this.choose=choose;step=dp(78);
        setOrientation(VERTICAL);setVisibility(GONE);setClickable(true);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x000a0b0d,0xc7090a0c,0xe40a0b0d,0xf90a0b0d,CameraStyle.BLACK,CameraStyle.BLACK}));
        setPadding(0,dp(18),0,dp(2));
        LinearLayout head=new LinearLayout(context);head.setGravity(Gravity.CENTER_VERTICAL);
        addView(head,-1,dp(50));
        manage=label("滤镜库",13);manage.setContentDescription("滤镜库");
        CameraStyle.left(manage,CameraGlyph.Symbol.ROLL,20,5,WHITE);
        manage.setFocusable(true);manage.setBackground(CameraStyle.quiet(manage,true));
        manage.setPadding(dp(12),0,dp(7),0);
        manage.setOnClickListener(v->openLibrary.run());head.addView(manage,dp(88),-1);
        LinearLayout caption=new LinearLayout(context);caption.setOrientation(VERTICAL);caption.setGravity(Gravity.CENTER);
        head.addView(caption,new LayoutParams(0,-1,1));
        title=label("",16);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);title.setHorizontallyScrolling(false);title.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);title.setTypeface(Typeface.create(getResources().getFont(R.font.interface_text),550,false));
        detail=label("",10);detail.setLetterSpacing(.065f);detail.setTextColor(0xffcccdd0);
        caption.addView(title,-1,dp(21));caption.addView(detail,-1,dp(16));
        close=label("完成",13);close.setContentDescription("完成");close.setOnClickListener(v->done.run());close.setTextColor(WHITE);
        close.setFocusable(true);close.setBackground(CameraStyle.quiet(close,true));
        CameraStyle.left(close,CameraGlyph.Symbol.CHECK,19,4,WHITE);close.setPadding(dp(24),0,dp(14),0);
        head.addView(close,dp(88),-1);
        rail=new Rail(context);row=new LinearLayout(context);
        rail.addView(row,-2,-1);addView(rail,-1,dp(93));
    }
    @Override protected void onMeasure(int width,int height){
        // A cropped preview can be much narrower than the physical display.
        boolean compact=MeasureSpec.getSize(width)<dp(296);
        int target=dp(compact?48:88);
        if(manage.getLayoutParams().width!=target){
            manage.getLayoutParams().width=target;close.getLayoutParams().width=target;
            manage.setText(compact?"":"滤镜库");close.setText(compact?"":"完成");
            manage.setCompoundDrawablePadding(dp(compact?0:5));close.setCompoundDrawablePadding(dp(compact?0:4));
            manage.setPadding(dp(compact?14:12),0,dp(compact?14:7),0);
            close.setPadding(dp(compact?14:24),0,dp(14),0);
        }
        super.onMeasure(width,height);
    }
    private int dp(int v){return Math.round(getResources().getDisplayMetrics().density*v);}
    private TextView label(String value,int size){
        TextView label=new TextView(getContext());
        label.setText(value);label.setTextColor(WHITE);label.setTextSize(size);
        label.setTypeface(getResources().getFont(R.font.interface_text));
        label.setSingleLine();label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);label.setShadowLayer(dp(3),0,1,0xbb000000);
        return label;
    }
    private final class Tile extends LinearLayout {
        final String id,name;
        final ImageView image;
        final TextView caption;
        final GradientDrawable border=new GradientDrawable();
        Bitmap photo;
        Tile(String id,int index){
            super(LookStrip.this.getContext());
            this.id=id;name=id.isEmpty()?"原色":library.name(id);
            setContentDescription(name);setOrientation(VERTICAL);setGravity(Gravity.CENTER_HORIZONTAL);
            setFocusable(true);setBackground(CameraStyle.quiet(this,true));setPadding(0,0,0,0);
            setOnClickListener(v->pick(index));
            FrameLayout frame=new FrameLayout(getContext());
            border.setCornerRadius(dp(9));frame.setBackground(border);addView(frame,dp(68),dp(68));
            image=new ImageView(getContext());image.setRotation(attitude);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable mat=new GradientDrawable();mat.setColor(0x663e3e3e);mat.setCornerRadius(dp(5));
            image.setBackground(mat);image.setClipToOutline(true);
            frame.addView(image,new FrameLayout.LayoutParams(dp(60),dp(60),Gravity.CENTER));
            caption=label(name,11);caption.setEllipsize(TextUtils.TruncateAt.MIDDLE);caption.setPadding(dp(2),0,dp(2),0);
            caption.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            caption.setHorizontallyScrolling(false);addView(caption,-1,dp(23));
        }
        void mark(boolean on){
            setSelected(on);border.setStroke(dp(2),on?RED:Color.TRANSPARENT);
            caption.setTextColor(on?RED:0xffc4c6ca);
        }
        void display(int[] argb){
            if(photo==null){
                photo=Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888);
                image.setImageBitmap(photo);
            }
            photo.setPixels(argb,0,SIDE,0,0,SIDE,SIDE);
            image.invalidate();
        }
        void clear(){
            image.setImageDrawable(null);photo=null;
        }
    }
    private final class Rail extends HorizontalScrollView {
        private boolean dragging;
        private int destination=-1;
        private final Runnable snap=()->{
            if(!open() || dragging || tiles.isEmpty())return;
            int index=Math.min(tiles.size()-1,Math.max(0,Math.round(getScrollX()/(float)step)));
            if(destination>=0){index=destination;destination=-1;}
            if(busy)index=selected;
            scrollTo(step*index,0);
            if(index!=selected)pick(index);
        };
        Rail(Context c){
            super(c);setHorizontalScrollBarEnabled(false);setOverScrollMode(OVER_SCROLL_NEVER);
            setContentDescription("滑动选择滤镜");
        }
        void reset(){
            removeCallbacks(snap);dragging=false;destination=-1;
        }
        void center(int index){
            destination=index;removeCallbacks(snap);
            smoothScrollTo(index*step,0);postDelayed(snap,100);
        }
        @Override protected void onMeasure(int ws,int hs){
            int gap=Math.max(0,(MeasureSpec.getSize(ws)-step)/2);
            row.setPadding(gap,0,gap,0);
            super.onMeasure(ws,hs);
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            if(open())post(()->{if(open())scrollTo(selected*step,0);});
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e){
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){reset();dragging=true;}
            boolean handled=super.dispatchTouchEvent(e);
            if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){
                dragging=false;removeCallbacks(snap);postDelayed(snap,80);
            }
            return handled;
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){
            super.onScrollChanged(x,y,oldX,oldY);
            if(!open())return;
            removeCallbacks(snap);
            if(!dragging)postDelayed(snap,80);
        }
    }
    boolean open(){return getVisibility()==VISIBLE;}
    boolean show(String current){
        File[] files=library.sorted();
        if(files.length==0)return false;
        if(worker==null){thread.start();worker=new Handler(thread.getLooper());}
        selected=0;addTile("");
        for(File file:files){
            if(current.equals(file.getName()))selected=tiles.size();
            addTile(file.getName());
        }
        tiles.get(selected).mark(true);setVisibility(VISIBLE);
        rail.post(()->{if(open())rail.scrollTo(step*selected,0);});
        return true;
    }
    private void addTile(String id){
        Tile tile=new Tile(id,tiles.size());tiles.add(tile);row.addView(tile,step,-1);
    }
    private void pick(int index){
        if(!open() || busy || index>=tiles.size())return;
        tiles.get(selected).mark(false);selected=index;
        Tile tile=tiles.get(index);tile.mark(true);rail.center(index);
        choose.accept(tile.id);
    }
    void status(String id,boolean loading,boolean busy,boolean nativeOnly,boolean developing){
        if(!open())return;
        this.busy=busy;manage.setEnabled(!loading && !busy);manage.setAlpha(manage.isEnabled()?1f:.55f);
        if(!loading && !tiles.get(selected).id.equals(id)){
            for(int i=0;i<tiles.size();i++)if(tiles.get(i).id.equals(id)){
                tiles.get(selected).mark(false);selected=i;tiles.get(i).mark(true);
                rail.center(i);break;
            }
        }
        Tile current=tiles.get(selected);
        title.setText(current.name);
        String note=developing?"XMP · RAW 显影":id.endsWith(".xmp")?"XMP · JPEG":"CUBE · JPEG";
        if(id.isEmpty())note="原始色彩";
        if(nativeOnly)note="主画面为系统原色";
        detail.setText(loading?"载入中…":note);
    }
    void hide(){
        if(!open())return;
        setVisibility(GONE);source(null,false);rail.reset();row.removeAllViews();tiles.clear();
        generation++;main.removeCallbacks(sample);
    }
    void libraryChanged(){
        if(worker!=null)worker.post(()->{previews.evictAll();broken.clear();});
    }
    void close(){
        hide();main.removeCallbacksAndMessages(null);
        if(worker!=null)thread.quitSafely();
    }
    void attitude(int degrees){
        attitude=degrees;
        // The HUD rotates its text. Keep each camera image upright with the main preview.
        for(Tile tile:tiles)tile.image.setRotation(degrees);
    }
    void source(SurfaceView view,boolean lowPower){
        if(!open())view=null;
        interval=lowPower?400:165;
        if(source==view)return;
        source=view;generation++;main.removeCallbacks(sample);
        if(view!=null)main.post(sample);
    }
    private void sample(){
        if(!open() || source==null)return;
        View frame=(View)source.getParent();
        int w=source.getWidth(),h=source.getHeight();
        if(frame==null || w<1 || h<1 || rail.getWidth()<1){
            main.postDelayed(sample,75);return;
        }
        int side=Math.min(frame.getWidth(),frame.getHeight());
        int token=generation;
        int center=Math.min(tiles.size()-1,Math.max(0,Math.round(rail.getScrollX()/(float)step)));
        int radius=rail.getWidth()/(step*2)+1;
        int start=Math.max(0,center-radius),end=Math.min(tiles.size(),center+radius+1);
        String[] ids=new String[end-start];
        for(int i=0;i<tiles.size();i++){
            Tile tile=tiles.get(i);
            if(i>=start && i<end)ids[i-start]=tile.id;
            else if(tile.photo!=null)tile.clear();
        }
        Consumer<int[]> deliver=pixels->{
            if(token==generation)worker.post(()->grade(token,pixels,ids,start));
        };
        if(source instanceof LivePreview){
            ((LivePreview)source).sampler.request(side/(float)w,side/(float)h,deliver);
        }else{
            Surface surface=source.getHolder().getSurface();
            worker.post(()->copyNative(surface,w,h,side,token,deliver));
        }
        // A surface can disappear without delivering its outstanding callback.
        main.postDelayed(sample,1100);
    }
    private void copyNative(Surface surface,int w,int h,int side,int token,Consumer<int[]> deliver){
        if(token!=generation || !surface.isValid())return;
        int sw=Math.min(256,Math.round(SIDE*w/(float)Math.max(1,side)));
        int sh=Math.min(256,Math.round(SIDE*h/(float)Math.max(1,side)));
        Bitmap copy=Bitmap.createBitmap(Math.max(SIDE,sw),Math.max(SIDE,sh),Bitmap.Config.ARGB_8888);
        try{
            PixelCopy.request(surface,copy,status->{
                if(token!=generation || status!=PixelCopy.SUCCESS)return;
                int[] pixels=new int[SIDE*SIDE];
                copy.getPixels(pixels,0,SIDE,(copy.getWidth()-SIDE)/2,(copy.getHeight()-SIDE)/2,SIDE,SIDE);
                deliver.accept(pixels);
            },worker);
        }catch(IllegalArgumentException | IllegalStateException ignored){/* Surface changed during readback. */}
    }
    private void grade(int token,int[] pixels,String[] ids,int start){
        int[][] result=new int[ids.length][];
        for(int i=0;i<ids.length;i++){
            if(token!=generation)return;
            String id=ids[i];
            if(id.isEmpty()){result[i]=pixels;continue;}
            if(broken.contains(id))continue;
            try{
                Cube cube=previews.get(id);
                if(cube==null){
                    cube=library.read(id).thumbnail();
                    previews.put(id,cube);
                }
                result[i]=pixels.clone();
                cube.apply(result[i],pixels.length);
            }catch(IOException | RuntimeException | OutOfMemoryError ex){broken.add(id);}
        }
        main.post(()->{
            if(token!=generation || !open())return;
            for(int i=0;i<result.length;i++)if(result[i]!=null)tiles.get(start+i).display(result[i]);
            main.removeCallbacks(sample);main.postDelayed(sample,interval);
        });
    }
}
