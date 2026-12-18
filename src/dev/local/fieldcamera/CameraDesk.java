package dev.local.fieldcamera;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Place chrome in shooting orientation while the camera Surface stays in sensor/display coordinates. */
final class CameraDesk extends ViewGroup {
    View header, rail, status, shelf, dock, notice;
    CameraStage stage;
    private final int[][] boxes=new int[7][4];
    private int attitude;
    private int physicalWidth,physicalHeight;
    private View[] slots;

    CameraDesk(Context context){super(context);}
    void mount(){
        slots=new View[]{header,rail,stage,status,shelf,dock,notice};
        for(View child:slots)addView(child);
    }
    boolean sideways(){return attitude%180!=0;}
    void attitude(int degrees){
        if(degrees==attitude)return;
        attitude=degrees;requestLayout();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void box(int i,int x,int y,int right,int bottom){
        boxes[i][0]=x;boxes[i][1]=y;boxes[i][2]=Math.max(x,right);boxes[i][3]=Math.max(y,bottom);
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        int pw=MeasureSpec.getSize(widthSpec),ph=MeasureSpec.getSize(heightSpec);
        physicalWidth=pw-getPaddingLeft()-getPaddingRight();
        physicalHeight=ph-getPaddingTop()-getPaddingBottom();
        boolean side=sideways();
        int w=side?physicalHeight:physicalWidth,h=side?physicalWidth:physicalHeight;
        boolean showRail=rail.getVisibility()!=GONE;
        if(side){
            // Use the portrait shutter end of the handset for both landscape grips.
            // Only take extra width when a full-height composition already fits.
            int extra=Math.max(0,w-Math.round(h*stage.frameAspect())-dp(showRail?282:228));
            int tools=dp(48)+Math.min(dp(18),extra/5);
            int lens=dp(63)+Math.min(dp(17),extra/5);
            int pro=showRail?dp(54)+Math.min(dp(12),extra/5):0;
            int modes=dp(46)+Math.min(dp(7),extra/8);
            int grip=dp(71)+Math.min(dp(23),extra/4);
            int modeStart=w-grip-modes,proStart=modeStart-pro,lensStart=proStart-lens;
            int margin=Math.min(dp(32),h/12);
            box(0,0,0,tools,h);
            box(2,tools,0,lensStart,h);
            box(4,lensStart,margin,proStart,h-margin);
            box(1,proStart,margin,modeStart,h-margin);
            box(3,modeStart,margin,w-grip,h-margin);
            box(5,w-grip,0,w,h);
            box(6,lensStart,h-margin,w,h);
            if(attitude==90){
                for(int[] bounds:boxes){
                    int left=w-bounds[2];bounds[2]=w-bounds[0];bounds[0]=left;
                }
            }
        }else{
            int top=Math.min(dp(54),h/10),lens=Math.min(dp(74),h/7);
            int pro=showRail?Math.min(dp(52),h/11):0;
            int mode=Math.min(dp(48),h/12),shutter=Math.min(dp(94),h/6);
            int room=Math.max(1,h-top-lens-pro-mode-shutter);
            int image=Math.min(room,Math.round(w*stage.frameAspect()));
            int slack=room-image;
            // Keep a square frame full-width and distribute spare space around the controls.
            int headerTop=Math.round(slack*.19f);
            top+=Math.min(dp(24),slack/7);
            lens+=Math.min(dp(25),slack/6);
            if(showRail)pro+=Math.min(dp(18),slack/10);
            mode+=Math.min(dp(22),slack/7);
            shutter+=Math.min(dp(42),slack/5);
            int frameTop=headerTop+top,lensTop=frameTop+image,proTop=lensTop+lens;
            int modeTop=proTop+pro,dockTop=modeTop+mode;
            box(0,0,headerTop,w,frameTop);box(2,0,frameTop,w,lensTop);
            box(4,0,lensTop,w,proTop);box(1,0,proTop,w,modeTop);
            box(3,0,modeTop,w,dockTop);box(5,0,dockTop,w,dockTop+shutter);
            box(6,dp(73),modeTop,w-dp(73),dockTop);
        }
        for(int i=0;i<slots.length;i++){
            View v=slots[i];if(v.getVisibility()==GONE)continue;
            int[] b=boxes[i];int bw=b[2]-b[0],bh=b[3]-b[1];
            boolean surface=v==stage && side;
            v.measure(MeasureSpec.makeMeasureSpec(surface?bh:bw,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(surface?bw:bh,MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(pw,ph);
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        for(int i=0;i<slots.length;i++){
            View v=slots[i];if(v.getVisibility()==GONE)continue;
            int[] bounds=boxes[i];float x=(bounds[0]+bounds[2])/2f,y=(bounds[1]+bounds[3])/2f,cx=x,cy=y;
            switch(attitude){
                case 90:cx=y;cy=physicalHeight-x;break;
                case 180:cx=physicalWidth-x;cy=physicalHeight-y;break;
                case 270:cx=physicalWidth-y;cy=x;break;
            }
            int width=v.getMeasuredWidth(),height=v.getMeasuredHeight();
            int vx=Math.round(cx-width/2f)+getPaddingLeft(),vy=Math.round(cy-height/2f)+getPaddingTop();
            v.layout(vx,vy,vx+width,vy+height);
            v.setRotation(v==stage?0:-attitude);
        }
    }
}
