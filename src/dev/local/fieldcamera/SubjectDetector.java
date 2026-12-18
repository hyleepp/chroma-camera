package dev.local.fieldcamera;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.*;
import org.tensorflow.lite.Interpreter;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;

/** EfficientDet Lite0 V1, uint8 RGB with built-in decoding and non-maximum suppression.
 *  The interpreter, bitmaps and scratch buffers all belong to one analysis thread. */
final class SubjectDetector implements AutoCloseable {
    private static final int SIDE=320;
    private final Bitmap input=Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888);
    private final Canvas canvas=new Canvas(input);
    private final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix toModel=new Matrix(),fromModel=new Matrix();
    private final int[] pixels=new int[SIDE*SIDE];
    private final byte[] packed=new byte[SIDE*SIDE*3];
    private final ByteBuffer rgb=ByteBuffer.allocateDirect(SIDE*SIDE*3).order(ByteOrder.nativeOrder());
    private final Object[] inputs={rgb};
    private final Map<Integer,Object> outputs=new HashMap<>();
    private final float[][][] boxes;
    private final float[][] classes,scores;
    private final float[] count=new float[1];
    private final Interpreter model;

    SubjectDetector(AssetManager assets)throws IOException{
        try(AssetFileDescriptor asset=assets.openFd("efficientdet_lite0.tflite");
            FileInputStream file=new FileInputStream(asset.getFileDescriptor())){
            MappedByteBuffer bytes=file.getChannel().map(FileChannel.MapMode.READ_ONLY,asset.getStartOffset(),asset.getLength());
            model=new Interpreter(bytes,new Interpreter.Options().setNumThreads(1).setUseXNNPACK(true));
        }
        model.allocateTensors();
        int n=model.getOutputTensor(0).shape()[1];
        boxes=new float[1][n][4];classes=new float[1][n];scores=new float[1][n];
        outputs.put(0,boxes);outputs.put(1,classes);outputs.put(2,scores);outputs.put(3,count);
    }
    static final class Hit {
        final int kind;
        final float confidence;
        final RectF box;
        Hit(int kind,float confidence,RectF box){this.kind=kind;this.confidence=confidence;this.box=box;}
    }
    /** Normalized composition in, normalized preview coordinates out. Rotate only the analysis image. */
    List<Hit> detect(Bitmap image,RectF visible,int angle){
        int w=image.getWidth(),h=image.getHeight();
        float scale=SIDE/Math.max(visible.width()*w,visible.height()*h);
        toModel.setTranslate(-visible.centerX()*w,-visible.centerY()*h);
        // The controls are drawn at -angle on the fixed portrait surface. Undo that rotation for inference.
        toModel.postScale(scale,scale);toModel.postRotate(angle);toModel.postTranslate(SIDE/2f,SIDE/2f);
        toModel.invert(fromModel);
        canvas.drawColor(0xff808080);
        canvas.save();canvas.concat(toModel);
        canvas.clipRect(visible.left*w,visible.top*h,visible.right*w,visible.bottom*h);
        canvas.drawBitmap(image,0,0,filter);canvas.restore();
        input.getPixels(pixels,0,SIDE,0,0,SIDE,SIDE);
        int k=0;
        for(int p:pixels){packed[k++]=(byte)(p>>16);packed[k++]=(byte)(p>>8);packed[k++]=(byte)p;}
        rgb.clear();rgb.put(packed);rgb.rewind();
        model.runForMultipleInputsOutputs(inputs,outputs);
        ArrayList<Hit> found=new ArrayList<>();
        for(int i=0;i<Math.min((int)count[0],boxes[0].length);i++){
            float score=scores[0][i];
            if(!(score>=.20f))continue;
            float[] b=boxes[0][i];
            RectF box=new RectF(b[1]*SIDE,b[0]*SIDE,b[3]*SIDE,b[2]*SIDE);
            fromModel.mapRect(box);box.set(box.left/w,box.top/h,box.right/w,box.bottom/h);
            if(!visible.contains(box.centerX(),box.centerY())||!box.intersect(visible))continue;
            found.add(new Hit((int)classes[0][i],score,box));
        }
        return found;
    }
    @Override public void close(){model.close();input.recycle();}
}
