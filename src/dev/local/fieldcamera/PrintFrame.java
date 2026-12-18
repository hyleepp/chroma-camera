package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** An outer paper margin on a finished JPEG. Sizes refer to the image, never the screen. */
final class PrintFrame {
    private PrintFrame(){}
    static final String PREF="white_frame";

    // Deliver upright pixels in one draw, even for a 1:1 crop. Avoid a third,
    // rotated full-size buffer. EXIF 5..8 swap the width and height.
    static Bitmap compose(Context context,Bitmap image,int orientation){
        boolean swap=orientation>=5 && orientation<=8;
        int w=swap?image.getHeight():image.getWidth(),h=swap?image.getWidth():image.getHeight();
        int unit=Math.min(w,h);
        int margin=Math.max(1,Math.round(.032f*unit)),foot=Math.max(2,Math.round(.098f*unit));
        int width=w+2*margin,height=h+margin+foot;
        Drawable mark=context.getDrawable(R.drawable.chroma_signature).mutate();
        int mw=Math.max(1,Math.round(.182f*unit));
        int mh=Math.max(1,Math.round(mw*(float)mark.getIntrinsicHeight()/mark.getIntrinsicWidth()));
        int x=(width-mw)/2,y=margin+h+(foot-mh)/2;
        mark.setBounds(x,y,x+mw,y+mh);
        Bitmap result=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        try{
            result.setHasAlpha(false);
            Canvas canvas=new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.save();
            canvas.translate(margin+w*.5f,margin+h*.5f);
            switch(orientation){
                case 2:canvas.scale(-1,1);break;
                case 3:canvas.rotate(180);break;
                case 4:canvas.scale(1,-1);break;
                case 5:canvas.scale(-1,1);canvas.rotate(90);break;
                case 6:canvas.rotate(90);break;
                case 7:canvas.scale(-1,1);canvas.rotate(270);break;
                case 8:canvas.rotate(270);break;
            }
            canvas.translate(-image.getWidth()*.5f,-image.getHeight()*.5f);
            // The matrix overload ignores density: exactly one source pixel per output pixel.
            canvas.drawBitmap(image,new Matrix(),null);
            canvas.restore();
            mark.draw(canvas);
            return result;
        }catch(RuntimeException|OutOfMemoryError e){
            result.recycle();throw e;
        }
    }
}
