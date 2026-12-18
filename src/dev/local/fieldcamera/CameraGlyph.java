package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Single-weight, 24-unit pictograms for the camera's physical controls. */
final class CameraGlyph extends Drawable {
    enum Symbol { PRINT, ASPECT, DIAL, SETTINGS, ROLL, GALLERY, INFO, LUT, CHECK, PENCIL, TRASH, ADD, CLOSE, FORWARD, OPEN, COMPARE,
        CAMERA, FILM, BACK, IMPORT, EXPORT, DIAGNOSIS, UNDO, REDO, RESET, LIGHT, COLOR, CURVES, GRADE, EFFECTS, METER, GRID }
    private final Symbol symbol;
    private final int size;
    private final int ink;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private int opacity=255;
    CameraGlyph(Context ctx,Symbol symbol,int dp,int color){
        this.symbol=symbol;ink=color;size=Math.round(dp*ctx.getResources().getDisplayMetrics().density);
        setBounds(0,0,size,size);
    }
    @Override public void draw(Canvas c){
        Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
        pen.setColor(ink);pen.setAlpha(Color.alpha(ink)*opacity/255);
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(1.55f);path.rewind();
        pen.setStrokeJoin(Paint.Join.ROUND);pen.setStrokeCap(Paint.Cap.ROUND);
        switch(symbol){
            case PRINT:
                c.drawRoundRect(3.5f,2.5f,20.5f,21.5f,1.8f,1.8f,pen);
                pen.setStrokeWidth(1.35f);
                c.drawRect(6.5f,5.5f,17.5f,14.5f,pen);
                c.drawLine(10,18,14,18,pen);break;
            case ASPECT:
                // Finder corners enclosing the recorded frame.
                for(int i=0;i<2;i++){
                    c.drawLine(6,3.5f,2,3.5f,pen);c.drawLine(2,3.5f,2,8,pen);
                    c.drawLine(18,3.5f,22,3.5f,pen);c.drawLine(22,3.5f,22,8,pen);
                    c.rotate(180,12,12);
                }
                pen.setStrokeWidth(1.35f);c.drawRoundRect(5.5f,7,18.5f,17,.8f,.8f,pen);
                break;
            case ROLL:
                // A 35 mm cartridge with a short, perforated leader.
                c.drawRoundRect(2.5f,4.5f,11.5f,20,2,2,pen);
                c.drawLine(5,2.5f,9,2.5f,pen);c.drawLine(5,22,9,22,pen);
                c.drawLine(3,9.5f,11,9.5f,pen);c.drawLine(3,15,11,15,pen);
                path.moveTo(12,6);path.lineTo(21,6);path.lineTo(21,13);path.lineTo(18,13);
                path.quadTo(16.5f,13,16.5f,14.5f);path.lineTo(16.5f,18);path.lineTo(12,18);
                c.drawPath(path,pen);c.drawPoint(14.5f,9,pen);c.drawPoint(18,9,pen);break;
            case DIAL:
                pen.setStrokeWidth(.82f);
                for(int j=0;j<28;j++){
                    pen.setColor(j==0?CameraStyle.INDEX:0xff979899);
                    pen.setAlpha(opacity);
                    c.drawLine(12,1,12,j%7==0?3.3f:2.1f,pen);
                    c.rotate(360f/28,12,12);
                }
                pen.setColor(ink);pen.setAlpha(opacity);pen.setStrokeWidth(1.2f);
                for(int i=0;i<2;i++){
                    float x=i==0?9.8f:14.2f,y=i==0?9.5f:14.5f;
                    c.drawLine(6,y,x-1.55f,y,pen);c.drawCircle(x,y,1.55f,pen);
                    c.drawLine(x+1.55f,y,18,y,pen);
                }break;
            case SETTINGS:
                for(int j=0;j<2;j++){
                    float x=j==1?15:9,y=7.5f+9*j;
                    c.drawLine(2.5f,y,x-2.75f,y,pen);c.drawCircle(x,y,2.75f,pen);c.drawLine(x+2.75f,y,21.5f,y,pen);
                }break;
            case METER:
                c.drawArc(2,4,22,24,195,150,false,pen);
                c.save();c.rotate(-60,12,14);
                for(int i=0;i<7;i++){c.drawLine(12,4,12,i%3==0?6.8f:5.4f,pen);c.rotate(20,12,14);}
                c.restore();
                c.drawLine(12,14,15,8.5f,pen);pen.setStyle(Paint.Style.FILL);c.drawCircle(12,14,1.65f,pen);
                pen.setStyle(Paint.Style.STROKE);c.drawLine(3,17,7,17,pen);
                c.drawLine(17,17,21,17,pen);c.drawLine(19,15,19,19,pen);break;
            case DIAGNOSIS:
                for(int j=0;j<4;j++){
                    c.drawLine(2.5f,7.5f,2.5f,4,pen);c.drawArc(2.5f,2.5f,5.5f,5.5f,180,90,false,pen);
                    c.drawLine(4,2.5f,7.5f,2.5f,pen);c.rotate(90,12,12);
                }
                c.drawCircle(11,11,4.4f,pen);c.drawLine(14.3f,14.3f,18,18,pen);break;
            case CAMERA:
                path.moveTo(4,6.5f);path.lineTo(7,6.5f);path.lineTo(9,3.5f);path.lineTo(15,3.5f);
                path.lineTo(17,6.5f);path.lineTo(20,6.5f);path.quadTo(22,6.5f,22,8.5f);path.lineTo(22,18);
                path.quadTo(22,20,20,20);path.lineTo(4,20);path.quadTo(2,20,2,18);path.lineTo(2,8.5f);
                path.quadTo(2,6.5f,4,6.5f);c.drawPath(path,pen);c.drawCircle(12,13,4,pen);break;
            case FILM:
                c.drawRoundRect(2,4,22,20,2,2,pen);c.drawLine(7,4,7,20,pen);c.drawLine(17,4,17,20,pen);
                for(int y=8;y<=16;y+=4){c.drawPoint(4.5f,y,pen);c.drawPoint(19.5f,y,pen);}break;
            case BACK:
                c.drawLine(4,12,21,12,pen);c.drawLine(4,12,11,5,pen);c.drawLine(4,12,11,19,pen);break;
            case IMPORT:
            case EXPORT:
                c.drawLine(3,15,3,19,pen);c.drawLine(3,19,21,19,pen);c.drawLine(21,19,21,15,pen);
                if(symbol==Symbol.EXPORT)c.rotate(180,12,9);
                c.drawLine(12,2.5f,12,15.5f,pen);c.drawLine(7,10.5f,12,15.5f,pen);c.drawLine(12,15.5f,17,10.5f,pen);break;
            case UNDO:
            case REDO:
                if(symbol==Symbol.REDO)c.scale(-1,1,12,12);
                c.drawLine(4,9,9,4,pen);c.drawLine(4,9,9,14,pen);
                path.moveTo(4,9);path.lineTo(15,9);path.cubicTo(22.5f,9,22.5f,20,15,20);
                path.lineTo(11.5f,20);c.drawPath(path,pen);break;
            case RESET:
                c.drawArc(3.5f,3.5f,20.5f,20.5f,-151,309,false,pen);
                c.drawLine(4.5f,3,4.5f,8,pen);c.drawLine(4.5f,8,9.5f,8,pen);break;
            case LIGHT:
                c.drawCircle(12,12,5.1f,pen);
                for(int j=0;j<8;j++){c.drawLine(12,1.5f,12,4.2f,pen);c.rotate(45,12,12);}break;
            case COLOR:
                c.drawCircle(12,12,9,pen);c.drawLine(12,3,12,21,pen);
                pen.setStyle(Paint.Style.FILL);c.drawArc(6,6,18,18,-90,180,true,pen);break;
            case CURVES:
                c.drawRoundRect(3,3,21,21,2,2,pen);
                path.moveTo(3,18);path.cubicTo(16,18,8,6,21,6);c.drawPath(path,pen);
                pen.setStyle(Paint.Style.FILL);c.drawCircle(12,12,1.85f,pen);break;
            case GRADE:
                c.drawCircle(12,8,5.5f,pen);c.drawCircle(7.5f,15.5f,5.5f,pen);
                c.drawCircle(16.5f,15.5f,5.5f,pen);break;
            case EFFECTS:
                c.drawRoundRect(3,3,21,21,2,2,pen);
                for(int y=0;y<4;y++)for(int x=0;x<4;x++){
                    pen.setStrokeWidth(.85f+.33f*(x+y));c.drawPoint(6.5f+3.65f*x,6.5f+3.65f*y,pen);
                }break;
            case GRID:
                for(int j=0;j<4;j++){
                    float x=3+10.5f*(j%2),y=3+10.5f*(j/2);c.drawRoundRect(x,y,x+7.5f,y+7.5f,1.5f,1.5f,pen);
                }break;
            case FORWARD:
                c.drawLine(9,5,16,12,pen);c.drawLine(16,12,9,19,pen);break;
            case OPEN:
                c.drawLine(13,3,21,3,pen);c.drawLine(21,3,21,11,pen);c.drawLine(21,3,10,14,pen);
                Path box=new Path();box.moveTo(18,14);box.lineTo(18,19);box.quadTo(18,21,16,21);box.lineTo(5,21);
                box.quadTo(3,21,3,19);box.lineTo(3,8);box.quadTo(3,6,5,6);box.lineTo(10,6);c.drawPath(box,pen);break;
            case COMPARE:
                c.drawCircle(12,12,8.5f,pen);pen.setStyle(Paint.Style.FILL);
                c.drawArc(3.5f,3.5f,20.5f,20.5f,90,180,true,pen);break;
            case GALLERY:
                Path book=new Path();book.moveTo(2,5);book.quadTo(7,4,12,7);book.quadTo(17,4,22,5);
                book.lineTo(22,18);book.quadTo(17,17,12,20);book.quadTo(7,17,2,18);book.close();
                c.drawPath(book,pen);c.drawLine(12,7,12,20,pen);break;
            case INFO:
                c.drawCircle(12,12,8.5f,pen);c.drawLine(12,11.7f,12,16,pen);
                pen.setStyle(Paint.Style.FILL);c.drawCircle(12,8,1,pen);break;
            case LUT:
                // A threaded photographic filter with a graduated glass face.
                c.drawCircle(12,12,9.6f,pen);
                c.rotate(-30,12,12);
                pen.setStyle(Paint.Style.FILL);pen.setAlpha(opacity*155/255);
                c.drawArc(5,5,19,19,180,180,true,pen);
                pen.setStyle(Paint.Style.STROKE);pen.setAlpha(opacity);pen.setStrokeWidth(1.3f);
                c.drawLine(5,12,19,12,pen);c.drawArc(5,5,19,19,26,47,false,pen);break;
            case CHECK:
                c.drawLine(4,12,9.5f,17.5f,pen);c.drawLine(9.5f,17.5f,20,6,pen);break;
            case PENCIL:
                Path nib=new Path();nib.moveTo(4,20);nib.lineTo(5.5f,14);nib.lineTo(16.8f,2.7f);
                nib.lineTo(21.3f,7.2f);nib.lineTo(10,18.5f);nib.close();c.drawPath(nib,pen);
                c.drawLine(14.2f,5.3f,18.7f,9.8f,pen);break;
            case TRASH:
                c.drawLine(4,7,20,7,pen);c.drawRoundRect(6.5f,7,17.5f,21,1.5f,1.5f,pen);
                c.drawRoundRect(9,3,15,7,1,1,pen);c.drawLine(10,10.5f,10,17.5f,pen);
                c.drawLine(14,10.5f,14,17.5f,pen);break;
            case ADD:
                c.drawLine(4,12,20,12,pen);c.drawLine(12,4,12,20,pen);break;
            case CLOSE:
                c.drawLine(6,6,18,18,pen);c.drawLine(6,18,18,6,pen);break;
        }
        c.restore();
    }
    @Override public int getIntrinsicWidth(){return size;}
    @Override public int getIntrinsicHeight(){return size;}
    @Override public void setAlpha(int alpha){if(opacity!=alpha){opacity=alpha;invalidateSelf();}}
    @Override public void setColorFilter(ColorFilter filter){pen.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
