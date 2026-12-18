package dev.local.fieldcamera;

import android.media.Image;
import android.media.ImageReader;
import java.nio.ByteBuffer;

/** ImageReader.close() also invalidates acquired images. Retire the reader after the last worker releases it. */
final class CaptureStream {
    final ImageReader reader;
    private final int capacity;
    private int held;
    private boolean retired;

    CaptureStream(int width,int height,int format,int capacity){
        this.capacity=capacity;
        reader=ImageReader.newInstance(width,height,format,capacity);
    }
    synchronized boolean hasRoom(){return !retired && held<capacity;}
    synchronized Frame acquire(){
        if(retired)return null;
        Image image=reader.acquireNextImage();
        if(image==null)return null;
        held++;
        return new Frame(this,image);
    }
    synchronized void retire(){
        if(retired)return;
        retired=true;
        reader.setOnImageAvailableListener(null,null);
        if(held==0)reader.close();
    }
    private synchronized void release(Image image){
        image.close();
        if(--held==0 && retired)reader.close();
    }
    static final class Frame implements AutoCloseable {
        private final CaptureStream owner;
        Image image;
        Frame(CaptureStream owner,Image image){this.owner=owner;this.image=image;}
        boolean capacityLimited(){return owner.capacity<SaveQueue.SLOTS;}
        ByteBuffer jpegBuffer(){return image.getPlanes()[0].getBuffer().slice().asReadOnlyBuffer();}
        @Override public void close(){
            if(image!=null){owner.release(image);image=null;}
        }
    }
}
