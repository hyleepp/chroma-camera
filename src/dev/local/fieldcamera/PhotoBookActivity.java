package dev.local.fieldcamera;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.*;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A single photograph at a time, in either orientation. */
public final class PhotoBookActivity extends Activity {
    private static final int INK=CameraStyle.SILVER, MUTED=0xffd0d0cb;
    private static final Uri COLLECTION=MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService files=Executors.newSingleThreadExecutor();
    private final ExecutorService images=Executors.newSingleThreadExecutor();
    private final LruCache<String,GalleryPhoto.Preview> cache=new LruCache<String,GalleryPhoto.Preview>(20*1024){
        @Override protected int sizeOf(String key,GalleryPhoto.Preview p){return Math.max(1,p.image.getAllocationByteCount()/1024);}
    };
    private List<Long> photos=Collections.emptyList();
    private PhotoPager pager;
    private TextView date,counter,message;
    private List<Long> moments=Collections.emptyList();
    private final java.text.DateFormat day=new java.text.SimpleDateFormat("yyyy.MM.dd",Locale.ROOT);
    private Button original;
    private int index,queryGeneration;
    private long anchor=-1;
    private boolean started,chrome=true;
    private FrameLayout toolbar;
    private GalleryTiles detail;
    private long restoreId=-1;
    private float restoreZoom=1,restoreX=.5f,restoreY=.5f;
    private final Runnable refresh=this::query;
    private final ContentObserver observer=new ContentObserver(main){
        @Override public void onChange(boolean self,Uri uri){
            main.removeCallbacks(refresh);
            if(started)main.postDelayed(refresh,180);
        }
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null){
            anchor=restoreId=state.getLong("photo",-1);
            restoreZoom=state.getFloat("zoom",1);restoreX=state.getFloat("center_x",.5f);restoreY=state.getFloat("center_y",.5f);
            chrome=state.getBoolean("chrome",true);
        }
        detail=new GalleryTiles(getContentResolver());
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);getWindow().setNavigationBarColor(0x33000000);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        pager=new PhotoPager();root.addView(pager,new FrameLayout.LayoutParams(-1,-1));
        message=label("",15,MUTED);root.addView(message,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        toolbar=new FrameLayout(this);
        toolbar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xd0000000,0x90000000,0x00000000}));
        root.addView(toolbar,new FrameLayout.LayoutParams(-1,dp(70),Gravity.TOP));
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets safe=in.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.navigationBars());
            FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)toolbar.getLayoutParams();
            int height=dp(70)+safe.top;
            if(params.height!=height){params.height=height;toolbar.setLayoutParams(params);}
            toolbar.setPadding(safe.left+dp(8),safe.top,safe.right+dp(8),dp(12));return in;
        });
        Button back=action("","返回取景",this::finish);
        back.setForeground(new CameraGlyph(this,CameraGlyph.Symbol.BACK,22,INK));back.setForegroundGravity(Gravity.CENTER);
        toolbar.addView(back,new FrameLayout.LayoutParams(dp(48),-1,Gravity.START));
        LinearLayout caption=new LinearLayout(this);caption.setOrientation(LinearLayout.VERTICAL);caption.setGravity(Gravity.CENTER);
        date=label("",15,INK);date.setLetterSpacing(.08f);date.setTypeface(getResources().getFont(R.font.lens_scale));
        caption.addView(date);
        counter=label("",12,MUTED);counter.setTypeface(getResources().getFont(R.font.lens_scale));
        counter.setFontFeatureSettings("tnum");caption.addView(counter);toolbar.addView(caption,new FrameLayout.LayoutParams(-2,-1,Gravity.CENTER));
        original=action("","查看原图",this::openOriginal);original.setVisibility(View.GONE);
        original.setForeground(new CameraGlyph(this,CameraGlyph.Symbol.OPEN,21,INK));original.setForegroundGravity(Gravity.CENTER);
        toolbar.addView(original,new FrameLayout.LayoutParams(-2,-1,Gravity.END));
        setContentView(root);showChrome(chrome);pager.requestFocus();
    }
    private void showChrome(boolean show){
        chrome=show;toolbar.setVisibility(show?View.VISIBLE:View.GONE);
        WindowInsetsController bars=getWindow().getInsetsController();
        if(bars!=null){
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if(show)bars.show(WindowInsets.Type.systemBars());else bars.hide(WindowInsets.Type.systemBars());
        }
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String name,int size,int color){
        TextView t=new TextView(this);t.setGravity(Gravity.CENTER);t.setText(name);
        t.setTextSize(size);t.setTextColor(color);t.setTypeface(getResources().getFont(R.font.interface_text));return t;
    }
    private Button action(String name,String description,Runnable click){
        Button b=new Button(this,null,android.R.attr.borderlessButtonStyle);
        b.setTypeface(getResources().getFont(R.font.interface_text));b.setLetterSpacing(.045f);
        b.setText(name);b.setContentDescription(description);b.setTextColor(INK);b.setTextSize(15);
        b.setMinWidth(dp(48));b.setMinimumWidth(dp(48));b.setPadding(dp(8),0,dp(8),0);b.setAllCaps(false);
        b.setBackground(CameraStyle.quiet(b,true));b.setOnClickListener(v->click.run());return b;
    }
    @Override protected void onStart(){
        super.onStart();started=true;getContentResolver().registerContentObserver(COLLECTION,true,observer);query();
    }
    @Override protected void onStop(){
        started=false;queryGeneration++;main.removeCallbacks(refresh);pager.cancelMotion();detail.clear();
        getContentResolver().unregisterContentObserver(observer);super.onStop();
    }
    @Override protected void onDestroy(){
        pager.cancelMotion();detail.stop();files.shutdownNow();images.shutdownNow();cache.evictAll();super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putLong("photo",anchor);out.putBoolean("chrome",chrome);
        GalleryPhoto p=pager.current();
        if(p!=null){out.putFloat("zoom",p.zoom);out.putFloat("center_x",p.cx);out.putFloat("center_y",p.cy);}
    }
    private void query(){
        if(!started)return;
        int generation=++queryGeneration;
        files.execute(()->{
            List<Long> found=new ArrayList<>(),dates=new ArrayList<>();
            try(Cursor c=PhotoStore.pictures(getContentResolver())){
                if(c==null)throw new IllegalStateException();
                while(c.moveToNext()){
                    found.add(c.getLong(0));long taken=c.getLong(1);
                    dates.add(taken>0?taken:c.getLong(2)*1000L);
                }
            }catch(RuntimeException error){
                main.post(()->{if(started && generation==queryGeneration && photos.isEmpty()){
                    message.setText("暂时无法读取画册，轻点重试");message.setOnClickListener(v->query());
                }});return;
            }
            main.post(()->{
                if(!started || generation!=queryGeneration)return;
                moments=dates;
                if(!found.equals(photos)){
                    int keep=found.indexOf(anchor);
                    index=keep>=0?keep:Math.min(index,Math.max(0,found.size()-1));
                    photos=found;pager.bind();
                }
                message.setOnClickListener(null);
                message.setVisibility(photos.isEmpty()?View.VISIBLE:View.GONE);
                message.setText(photos.isEmpty()?"还没有照片":"");
                if(photos.isEmpty())showChrome(true);else pager.requestDetail();
                updatePosition();
            });
        });
    }
    private void updatePosition(){
        boolean empty=photos.isEmpty();
        anchor=empty?-1:photos.get(index);
        date.setText(empty||moments.get(index)<=0?"":day.format(new Date(moments.get(index))));
        counter.setText(empty?"":(index+1)+"  /  "+photos.size());
        original.setVisibility(empty?View.GONE:View.VISIBLE);
        pager.setImportantForAccessibility(empty?View.IMPORTANT_FOR_ACCESSIBILITY_NO:View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        pager.setContentDescription(empty?null:"第 "+(index+1)+" 张照片，共 "+photos.size()+" 张");
    }
    private void openOriginal(){
        if(photos.isEmpty())return;
        Uri uri=ContentUris.withAppendedId(COLLECTION,photos.get(index));
        try{startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
        catch(ActivityNotFoundException|SecurityException error){Toast.makeText(this,"系统无法打开原图",Toast.LENGTH_SHORT).show();}
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int key=e.getKeyCode();
        if(key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT){
            if(e.getAction()==KeyEvent.ACTION_DOWN)pager.turn(key==KeyEvent.KEYCODE_DPAD_RIGHT?1:-1);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private final class PhotoPager extends FrameLayout {
        private final GalleryPhoto[] pages=new GalleryPhoto[3];
        private final ViewConfiguration config=ViewConfiguration.get(PhotoBookActivity.this);
        private final int slop=config.getScaledTouchSlop(),gap=dp(10);
        private final GestureDetector taps;
        private final OverScroller fling=new OverScroller(PhotoBookActivity.this);
        private int flingX,flingY,pointer=-1;
        private float downX,downY,lastX,lastY,offset,focusX,focusY,span;
        private boolean dragging,horizontal,multi,doubleTap;
        private VelocityTracker speed;
        private ValueAnimator slide,zoomMotion;
        private boolean boosted;
        private void legacyRefresh(boolean moving){
            if(Build.VERSION.SDK_INT>=35 || moving==boosted)return;
            boosted=moving;
            float preferred=0;
            Display display=getDisplay();
            if(moving && display!=null){
                Display.Mode active=display.getMode();
                for(Display.Mode m:display.getSupportedModes())
                    if(m.getPhysicalWidth()==active.getPhysicalWidth() && m.getPhysicalHeight()==active.getPhysicalHeight()
                            && m.getRefreshRate()>60)preferred=Math.max(preferred,m.getRefreshRate());
            }
            WindowManager.LayoutParams lp=getWindow().getAttributes();
            if(lp.preferredRefreshRate!=preferred){lp.preferredRefreshRate=preferred;getWindow().setAttributes(lp);}
        }
        private final Runnable sharpen=()->{
            GalleryPhoto p=current();
            if(pointer==-1 && slide==null && zoomMotion==null && fling.isFinished())legacyRefresh(false);
            if(started && pointer==-1 && fling.isFinished() && p!=null && p.needsDetail() && offset==0)detail.request(p);
        };

        PhotoPager(){
            super(PhotoBookActivity.this);setFocusableInTouchMode(true);setClickable(true);
            if(Build.VERSION.SDK_INT>=35)setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH);
            taps=new GestureDetector(getContext(),new GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent e){return true;}
                @Override public boolean onSingleTapConfirmed(MotionEvent e){return performClick();}
                @Override public boolean onDoubleTap(MotionEvent e){
                    GalleryPhoto p=current();
                    if(p!=null){doubleTap=true;animateZoom(p.doubleTapZoom(),e.getX(),e.getY());}
                    return true;
                }
            });
            taps.setIsLongpressEnabled(false);
        }
        private void pinch(MotionEvent e,int skip,boolean apply){
            int a=skip==0?1:0,b=a+1;
            if(b==skip)b++;
            if(b>=e.getPointerCount()){span=0;return;}
            float dx=e.getX(b)-e.getX(a),dy=e.getY(b)-e.getY(a);
            float length=(float)Math.hypot(dx,dy);
            float x=e.getX(a)+dx*.5f,y=e.getY(a)+dy*.5f;
            GalleryPhoto p=current();
            if(apply && span>1 && length>1 && p!=null)p.scaleAt(p.zoom*length/span,focusX,focusY,x,y);
            span=length;focusX=x;focusY=y;
        }
        @Override public boolean performClick(){super.performClick();showChrome(!chrome);return true;}
        GalleryPhoto current(){return pages[1];}
        private boolean canTurn(int dir){return dir!=0 && index+dir>=0 && index+dir<photos.size();}
        private void stopZoom(){
            if(zoomMotion!=null){zoomMotion.removeAllListeners();zoomMotion.cancel();zoomMotion=null;}
            fling.forceFinished(true);
        }
        private void cancelSlide(){if(slide!=null){slide.removeAllListeners();slide.cancel();slide=null;}}
        void cancelMotion(){
            cancelSlide();stopZoom();removeCallbacks(sharpen);pointer=-1;releaseSpeed();move(0);legacyRefresh(false);
        }
        void requestDetail(){removeCallbacks(sharpen);if(started)postDelayed(sharpen,65);}
        private void animateZoom(float target,float x,float y){
            GalleryPhoto p=current();if(p==null||p.preview==null)return;
            stopZoom();legacyRefresh(true);zoomMotion=ValueAnimator.ofFloat(p.zoom,target);zoomMotion.setDuration(190);
            zoomMotion.setInterpolator(new DecelerateInterpolator());
            zoomMotion.addUpdateListener(a->p.scaleAt((float)a.getAnimatedValue(),x,y,x,y));
            zoomMotion.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator a){zoomMotion=null;requestDetail();}});
            zoomMotion.start();
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);info.setScrollable(photos.size()>1);
            if(canTurn(1))info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,"下一张"));
            if(canTurn(-1))info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,"上一张"));
            if(current()!=null)info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.gallery_zoom,current().zoom>1?"还原大小":"放大照片"));
        }
        @Override public boolean performAccessibilityAction(int action,Bundle args){
            if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && canTurn(1)){turn(1);return true;}
            if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && canTurn(-1)){turn(-1);return true;}
            if(action==R.id.gallery_zoom && current()!=null){animateZoom(current().doubleTapZoom(),getWidth()/2f,getHeight()/2f);return true;}
            return super.performAccessibilityAction(action,args);
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            post(()->{if(!isDestroyed()){bind();requestDetail();}});
        }
        void bind(){
            if(getWidth()==0||getHeight()==0)return;
            GalleryPhoto previous=current();GalleryPhoto[] old=pages.clone();
            int w=Math.min(2600,getWidth()),h=Math.min(2600,getHeight());
            boolean same=!photos.isEmpty() && previous!=null && previous.id==photos.get(index);
            if(!same){cancelMotion();detail.clear();}
            for(int slot:new int[]{1,2,0}){
                int at=index+slot-1;GalleryPhoto page=null;
                if(at>=0 && at<photos.size()){
                    long id=photos.get(at);
                    for(GalleryPhoto candidate:old)if(candidate!=null && candidate.id==id){page=candidate;break;}
                    if(page==null){page=new GalleryPhoto(getContext(),id);addView(page,new LayoutParams(-1,-1));}
                    if(slot!=1)page.reset();
                    else if(restoreId==id){
                        page.zoom=restoreZoom;page.cx=restoreX;page.cy=restoreY;restoreId=-1;
                    }
                    load(page,w,h);
                }
                pages[slot]=page;
            }
            for(GalleryPhoto p:old)if(p!=null && p!=pages[0] && p!=pages[1] && p!=pages[2]){p.previewKey=null;removeView(p);}
            move(same?offset:0);requestDetail();
        }
        private void load(GalleryPhoto page,int w,int h){
            String key=page.id+"@"+w+"x"+h;
            if(key.equals(page.previewKey))return;
            page.previewKey=key;
            GalleryPhoto.Preview hit=cache.get(key);
            if(hit!=null){if(page.preview!=hit)page.display(hit);return;}
            images.execute(()->{
                if(!key.equals(page.previewKey))return;
                try{
                    Uri uri=ContentUris.withAppendedId(COLLECTION,page.id);
                    int[] fullWidth=new int[1];
                    Bitmap image=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),uri),(d,info,src)->{
                        Size size=info.getSize();fullWidth[0]=size.getWidth();
                        float scale=Math.min(1f,Math.min((float)w/size.getWidth(),(float)h/size.getHeight()));
                        d.setTargetSize(Math.max(1,Math.round(size.getWidth()*scale)),Math.max(1,Math.round(size.getHeight()*scale)));
                        d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
                    if(!key.equals(page.previewKey)){image.recycle();return;}
                    image.prepareToDraw();
                    GalleryPhoto.Preview preview=new GalleryPhoto.Preview(image,fullWidth[0]);
                    main.post(()->{
                        if(!key.equals(page.previewKey) || isDestroyed()){image.recycle();return;}
                        cache.put(key,preview);page.display(preview);if(current()==page)requestDetail();
                    });
                }catch(Exception|OutOfMemoryError e){
                    main.post(()->{if(key.equals(page.previewKey) && !isDestroyed()){page.previewKey=null;page.failed=true;page.invalidate();}});
                }
            });
        }
        private void move(float dx){
            offset=dx;
            for(int i=0;i<3;i++)if(pages[i]!=null)pages[i].setTranslationX((i-1)*(getWidth()+gap)+dx);
        }
        void turn(int direction){
            if(slide!=null)slide.end();
            if(photos.isEmpty())return;
            int dir=canTurn(direction)?direction:0;
            if(dir==0 && offset==0){requestDetail();return;}
            stopZoom();legacyRefresh(true);slide=ValueAnimator.ofFloat(offset,-dir*(getWidth()+gap));
            slide.setDuration(185);slide.setInterpolator(new DecelerateInterpolator());
            slide.addUpdateListener(a->move((float)a.getAnimatedValue()));
            slide.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator a){
                slide=null;move(0);
                if(dir!=0 && canTurn(dir)){index+=dir;updatePosition();bind();}
                else requestDetail();
            }});
            slide.start();
        }
        private void drag(float dx,float dy){
            GalleryPhoto p=current();if(p==null)return;
            if(offset!=0){
                float next=offset+dx;
                if(next*offset>=0){move(Math.max(-getWidth(),Math.min(getWidth(),next)));return;}
                dx=next;move(0);
            }
            float beyond=p.pan(dx,dy);
            if(horizontal && !multi && Math.abs(beyond)>.1f && canTurn(beyond<0?1:-1))move(beyond);
        }
        private void releaseSpeed(){if(speed!=null){speed.recycle();speed=null;}}
        private void panFling(GalleryPhoto p,float vx,float vy){
            if(p==null || p.zoom<=1)return;
            int minX=Math.min(0,Math.round(getWidth()-p.left()-p.widthAtZoom())),maxX=Math.max(0,Math.round(-p.left()));
            int minY=Math.min(0,Math.round(getHeight()-p.top()-p.heightAtZoom())),maxY=Math.max(0,Math.round(-p.top()));
            flingX=flingY=0;fling.fling(0,0,Math.round(vx),Math.round(vy),minX,maxX,minY,maxY);postInvalidateOnAnimation();
        }
        @Override public void computeScroll(){
            if(fling.computeScrollOffset() && current()!=null){
                int x=fling.getCurrX(),y=fling.getCurrY();current().pan(x-flingX,y-flingY);flingX=x;flingY=y;
                if(!fling.isFinished())postInvalidateOnAnimation();else requestDetail();
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(photos.isEmpty())return false;
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                if(slide!=null)slide.end();
                legacyRefresh(true);stopZoom();removeCallbacks(sharpen);multi=doubleTap=dragging=horizontal=false;span=0;
                pointer=e.getPointerId(0);downX=lastX=e.getX();downY=lastY=e.getY();
                releaseSpeed();speed=VelocityTracker.obtain();
            }
            if(speed!=null)speed.addMovement(e);
            taps.onTouchEvent(e);
            if(action==MotionEvent.ACTION_POINTER_DOWN){
                multi=true;doubleTap=false;stopZoom();move(0);pinch(e,-1,false);
            }
            switch(action){
                case MotionEvent.ACTION_MOVE:{
                    if(e.getPointerCount()>1){pinch(e,-1,true);break;}
                    int i=e.findPointerIndex(pointer);if(i<0 || doubleTap)break;
                    float x=e.getX(i),y=e.getY(i),dx=x-downX,dy=y-downY;
                    if(!dragging && Math.max(Math.abs(dx),Math.abs(dy))>slop){dragging=true;horizontal=Math.abs(dx)>Math.abs(dy);}
                    if(dragging){drag(x-lastX,y-lastY);lastX=x;lastY=y;}
                    break;
                }
                case MotionEvent.ACTION_POINTER_UP:{
                    pinch(e,e.getActionIndex(),false);
                    int i=e.getActionIndex()==0?1:0;
                    pointer=e.getPointerId(i);lastX=downX=e.getX(i);lastY=downY=e.getY(i);dragging=false;
                    break;
                }
                case MotionEvent.ACTION_UP:{
                    float vx=0,vy=0;
                    if(speed!=null){speed.computeCurrentVelocity(1000,config.getScaledMaximumFlingVelocity());vx=speed.getXVelocity(pointer);vy=speed.getYVelocity(pointer);}
                    if(offset!=0){
                        boolean flick=offset*vx>0 && Math.abs(offset)>slop && Math.abs(vx)>config.getScaledMinimumFlingVelocity()*4;
                        turn(Math.abs(offset)>getWidth()*.17f || flick?(offset<0?1:-1):0);
                    }else if(dragging && !multi && !doubleTap)panFling(current(),vx,vy);
                    pointer=-1;releaseSpeed();requestDetail();break;
                }
                case MotionEvent.ACTION_CANCEL:pointer=-1;releaseSpeed();turn(0);break;
            }
            return true;
        }
    }
}
