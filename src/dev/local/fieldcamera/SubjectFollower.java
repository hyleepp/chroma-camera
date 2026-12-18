package dev.local.fieldcamera;

import android.graphics.Bitmap;
import android.graphics.RectF;

/** A single moving subject. All coordinates, including the crop, refer to the uncut preview. */
final class SubjectFollower {
    private final SubjectDetector detector;
    private final SubjectTracker.Patch patch;
    private final int[] pixels;
    private RectF target,pending;
    private int kind=-1,candidate=-1,misses;
    private boolean hasPatch,detail;
    private float anchorX,anchorY;
    private long nextDetection,lastSeen;

    SubjectFollower(SubjectDetector detector,int width,int height){
        this.detector=detector;
        patch=new SubjectTracker.Patch(width,height);
        pixels=new int[width*height];
    }
    static final class Result {
        final RectF box;
        final int delay;
        Result(RectF box,int delay){this.box=box;this.delay=delay;}
    }
    private static boolean related(RectF a,RectF b){
        if(a==null||b==null)return false;
        float dx=(a.centerX()-b.centerX())/Math.max(.10f,Math.max(a.width(),b.width()));
        float dy=(a.centerY()-b.centerY())/Math.max(.10f,Math.max(a.height(),b.height()));
        return dx*dx+dy*dy<.85f;
    }
    private static RectF detailCrop(RectF visible,RectF track,int w,int h){
        float shortEdge=Math.min(visible.width()*w,visible.height()*h);
        float side=track==null?shortEdge:Math.min(shortEdge,Math.max(.6f*shortEdge,
                Math.max(track.width()*w,track.height()*h)*2.3f));
        float x=track==null?visible.centerX():track.centerX(),y=track==null?visible.centerY():track.centerY();
        float left=Math.max(visible.left,Math.min(visible.right-side/w,x-side/(2*w)));
        float top=Math.max(visible.top,Math.min(visible.bottom-side/h,y-side/(2*h)));
        return new RectF(left,top,left+side/w,top+side/h);
    }
    private void clear(){
        target=pending=null;kind=candidate=-1;misses=0;hasPatch=false;nextDetection=0;
    }
    Result step(Bitmap image,RectF visible,int angle,long now,boolean eco){
        if(target!=null && now-lastSeen>1100)clear();
        // Match a small textured patch between detections. Never turn a patch into a
        // detection: a stationary background must not keep an absent subject locked.
        if(target!=null && hasPatch){
            image.getPixels(pixels,0,patch.width,0,0,patch.width,patch.height);
            hasPatch=patch.move(pixels);
            if(hasPatch){
                RectF p=patch.bounds();
                target.offset(p.centerX()-anchorX,p.centerY()-anchorY);
                anchorX=p.centerX();anchorY=p.centerY();
                if(!visible.contains(target.centerX(),target.centerY()))clear();
            }else nextDetection=0;
        }
        if(now>=nextDetection){
            RectF crop=visible;
            if(detail && (target==null || Math.max(target.width()/visible.width(),target.height()/visible.height())<.58f))
                crop=detailCrop(visible,target==null?pending:target,patch.width,patch.height);
            detail=!detail;
            SubjectDetector.Hit best=null;
            float rank=-1;
            for(SubjectDetector.Hit hit:detector.detect(image,crop,angle)){
                // Zero-based COCO indices from this model's embedded labels. Ignore furniture.
                int id=hit.kind;
                boolean person=id==0,pet=id==16||id==17;
                if(!person && (id<15||id>24))continue;
                RectF b=hit.box;
                if(Math.min(b.width()/visible.width(),b.height()/visible.height())<.043f)continue;
                boolean same=id==kind && related(target,b);
                if(target!=null && !same)continue;
                if(hit.confidence<(same?.26f:person?.51f:pet?.33f:.48f))continue;
                float dx=(b.centerX()-visible.centerX())/visible.width(),dy=(b.centerY()-visible.centerY())/visible.height();
                float score=hit.confidence-.45f*(dx*dx+dy*dy)+(pet?.08f:0);
                if(score>rank){rank=score;best=hit;}
            }
            if(best!=null){
                // Require a second consistent observation for weaker detections.
                if(target==null && best.confidence<.55f && !(candidate==best.kind && related(pending,best.box))){
                    candidate=best.kind;pending=best.box;detail=true;
                    return new Result(null,eco?230:100);
                }
                RectF b=best.box;
                if(target!=null){
                    float keep=hasPatch?.46f:.18f;
                    b.set(b.left+(target.left-b.left)*keep,b.top+(target.top-b.top)*keep,
                          b.right+(target.right-b.right)*keep,b.bottom+(target.bottom-b.bottom)*keep);
                }
                pending=null;candidate=-1;kind=best.kind;target=b;lastSeen=now;misses=0;
                image.getPixels(pixels,0,patch.width,0,0,patch.width,patch.height);
                hasPatch=patch.seed(pixels,b.centerX(),b.centerY());
                if(hasPatch){RectF p=patch.bounds();anchorX=p.centerX();anchorY=p.centerY();}
                nextDetection=now+(eco?550:320);
            }else{
                pending=null;candidate=-1;
                if(target!=null && (++misses>=2 || now-lastSeen>750))clear();
                nextDetection=now+(target==null?0:eco?210:120);
            }
        }
        if(target==null)return new Result(null,eco?520:245);
        RectF clipped=new RectF(target);clipped.intersect(visible);
        return new Result(clipped,hasPatch?(eco?140:75):(eco?210:125));
    }
}
