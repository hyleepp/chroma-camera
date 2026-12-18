package dev.local.fieldcamera;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.FrameLayout;

/** Keep the platform's accessible dialog controls aligned with the shooting controls. */
final class DialogDesk extends FrameLayout {
    private int angle;
    private final int margin,maxWidth;
    private final View panel;
    private final Window window;

    static DialogDesk attach(AlertDialog dialog,int degrees){
        Window window=dialog.getWindow();
        ViewGroup content=dialog.findViewById(android.R.id.content);
        if(window==null||content==null||content.getChildCount()!=1)return null;
        View panel=content.getChildAt(0);content.removeView(panel);
        DialogDesk desk=new DialogDesk(dialog,panel);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setDimAmount(.58f);
        window.setLayout(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT);
        content.addView(desk,new LayoutParams(-1,-1));
        desk.attitude(degrees);return desk;
    }
    private DialogDesk(AlertDialog dialog,View panel){
        super(dialog.getContext());this.panel=panel;window=dialog.getWindow();
        float d=getResources().getDisplayMetrics().density;
        margin=Math.round(13*d);maxWidth=Math.round(490*d);
        GradientDrawable surface=new GradientDrawable();surface.setColor(CameraStyle.GRAPHITE);surface.setCornerRadius(18*d);
        surface.setStroke(1,0xff424446);
        panel.setBackground(surface);panel.setClipToOutline(true);panel.setClickable(true);
        addView(panel,new LayoutParams(-2,-2));setOnClickListener(v->dialog.dismiss());
    }
    void attitude(int degrees){
        angle=degrees;requestLayout();
        WindowInsetsController bars=window.getInsetsController();
        if(bars!=null){
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if(degrees%180!=0)bars.hide(WindowInsets.Type.systemBars());else bars.show(WindowInsets.Type.systemBars());
        }
    }
    @Override protected void onMeasure(int wSpec,int hSpec){
        int w=MeasureSpec.getSize(wSpec),h=MeasureSpec.getSize(hSpec);boolean side=angle%180!=0;
        int width=Math.max(1,Math.min(maxWidth,(side?h:w)-2*margin));
        int height=Math.max(1,(side?w:h)-2*margin);
        panel.measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(height,MeasureSpec.AT_MOST));
        setMeasuredDimension(w,h);
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        int pw=panel.getMeasuredWidth(),ph=panel.getMeasuredHeight();
        int x=(getWidth()-pw)/2,y=(getHeight()-ph)/2;
        panel.layout(x,y,x+pw,y+ph);panel.setRotation(-angle);
    }
}
