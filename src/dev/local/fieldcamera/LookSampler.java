package dev.local.fieldcamera;

import android.opengl.Matrix;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static android.opengl.GLES30.*;

/** One small, ungraded center crop shared by all the visible look tiles.
 * The GL thread checks the readback fence on subsequent frames without waiting. */
final class LookSampler {
    static final int SIDE=96;
    private static final int BYTES=SIDE*SIDE*4;
    private final int[] framebuffer=new int[1], color=new int[1], buffer=new int[1];
    private final float[] crop=new float[16];
    private long fence;
    private Request pending;
    private final AtomicReference<Request> next=new AtomicReference<>();

    private static final class Request {
        final float x,y;
        final Consumer<int[]> done;
        Request(float x,float y,Consumer<int[]> done){this.x=x;this.y=y;this.done=done;}
    }
    void request(float x,float y,Consumer<int[]> done){
        next.set(new Request(x,y,done));
    }
    void reset(){
        // The old objects belong to the destroyed EGL context.
        next.set(null);pending=null;fence=0;framebuffer[0]=0;
    }
    private void allocate(){
        glGenFramebuffers(1,framebuffer,0);
        glBindFramebuffer(GL_FRAMEBUFFER,framebuffer[0]);
        glGenRenderbuffers(1,color,0);
        glBindRenderbuffer(GL_RENDERBUFFER,color[0]);
        glRenderbufferStorage(GL_RENDERBUFFER,GL_RGBA8,SIDE,SIDE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,color[0]);
        glBindRenderbuffer(GL_RENDERBUFFER,0);
        glGenBuffers(1,buffer,0);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,buffer[0]);
        glBufferData(GL_PIXEL_PACK_BUFFER,BYTES,null,GL_STREAM_READ);
    }
    void draw(float[] transform,int matrix,int edge,int shaper,int width,int height,Cube table){
        if(pending!=null){
            int result=glClientWaitSync(fence,0,0);
            if(result==GL_TIMEOUT_EXPIRED)return;
            glDeleteSync(fence);
            Request request=pending;pending=null;
            if(result!=GL_WAIT_FAILED){
                glBindBuffer(GL_PIXEL_PACK_BUFFER,buffer[0]);
                ByteBuffer pixels=(ByteBuffer)glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,BYTES,GL_MAP_READ_BIT);
                if(pixels!=null){
                    int[] argb=new int[SIDE*SIDE];
                    for(int i=0;i<argb.length;i++){
                        int r=pixels.get()&255,g=pixels.get()&255,b=pixels.get()&255;
                        pixels.get();
                        argb[i]=0xff000000|(r<<16)|(g<<8)|b;
                    }
                    if(glUnmapBuffer(GL_PIXEL_PACK_BUFFER))request.done.accept(argb);
                }
                glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            }
        }
        if(next.get()==null)return;
        Request request=next.getAndSet(null);
        if(framebuffer[0]==0)allocate();
        else{
            glBindFramebuffer(GL_FRAMEBUFFER,framebuffer[0]);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,buffer[0]);
        }
        System.arraycopy(transform,0,crop,0,16);
        Matrix.translateM(crop,0,(1-request.x)/2,(1+request.y)/2,0);
        Matrix.scaleM(crop,0,request.x,-request.y,1);
        glViewport(0,0,SIDE,SIDE);
        glUniformMatrix4fv(matrix,1,false,crop,0);
        glUniform1i(edge,0);glUniform1i(shaper,0);
        glDrawArrays(GL_TRIANGLES,0,3);
        glReadPixels(0,0,SIDE,SIDE,GL_RGBA,GL_UNSIGNED_BYTE,0);
        fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        pending=request;
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        glViewport(0,0,width,height);
        glUniform1i(edge,table==null?0:table.edge);
        glUniform1i(shaper,table==null || table.simpleGrid?0:1);
    }
}
