package dev.local.fieldcamera;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Size;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import static android.opengl.GLES30.*;

/** Shared SurfaceTexture preview for live color and vendor portrait sessions. */
final class LivePreview extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Listener {
        void inputReady(LivePreview view, Surface input);
        void failed(LivePreview view, String reason);
    }

    final PreviewRateHint rateHint;
    final CameraCatalog.Lens lens;
    final Size renderSize,sourceSize;
    private volatile float measuredFps;
    private int drawn;
    private long sampleStart,lastTimestamp;
    float measuredFps(){return measuredFps;}
    private volatile int maxFps=60;
    private volatile boolean sensorPaced;
    // Only the frame notification looper touches these scheduling fields.
    private long nextDrawNanos;
    private final AtomicBoolean renderQueued=new AtomicBoolean();
    private boolean scheduled;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread signalThread=new HandlerThread("LUT frames");
    private final Handler signals;
    private final int[] textures = new int[3];
    private final float[] transform = new float[16];
    private final AtomicBoolean newFrame = new AtomicBoolean();
    private volatile boolean stopped;
    private volatile Cube requested;
    // Owned by the GL thread.
    private Cube uploaded;
    private Surface input;
    private SurfaceTexture stream;
    private boolean hasFrame, failed;
    final LookSampler sampler=new LookSampler();
    volatile long lastFrameAt;
    private volatile LongConsumer nextFrame;
    void measureNextFrame(long since,LongConsumer callback){
        nextFrame=stamp->{if(stamp>=since)callback.accept(stamp);};
    }
    private int program,matrixLocation,edgeLocation,shaperLocation,width,height;

    private final Runnable drawLatest=()->{
        scheduled=false;
        if(stopped || !newFrame.get() || !renderQueued.compareAndSet(false,true))return;
        long now=System.nanoTime(),period=1_000_000_000L/maxFps;
        // Keep a fractional-period clock; late wakeups must not permanently lower 30 or 60 fps.
        if(Math.abs(now-nextDrawNanos)>period/2)nextDrawNanos=now;
        nextDrawNanos+=period;
        requestRender();
    };

    LivePreview(Context context, CameraCatalog.Lens lens, boolean swapped, Cube cube, Size source, Listener listener) {
        super(context);
        this.lens = lens;
        this.listener = listener;
        requested = cube;
        signalThread.start();
        signals=new Handler(signalThread.getLooper());
        rateHint=new PreviewRateHint(getHolder());
        sourceSize=source;
        setZOrderMediaOverlay(true);
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        float scale=Math.min(1f,960f/Math.max(source.getWidth(),source.getHeight()));
        Size size=new Size(Math.max(1,Math.round(source.getWidth()*scale)),Math.max(1,Math.round(source.getHeight()*scale)));
        renderSize=size;
        getHolder().setFixedSize(swapped ? size.getHeight() : size.getWidth(),
                                 swapped ? size.getWidth() : size.getHeight());
    }

    void frameLimit(int fps,boolean followSensor){
        rateHint.set(fps);
        if(fps<=0 || stopped || (maxFps==fps && sensorPaced==followSensor))return;
        maxFps=fps;sensorPaced=followSensor;
        signals.post(()->{
            signals.removeCallbacks(drawLatest);scheduled=false;nextDrawNanos=0;scheduleFrame();
        });
    }
    private void scheduleFrame(){
        if(stopped || scheduled || renderQueued.get() || !newFrame.get())return;
        // When Camera2 already supplies the target cadence, a second timer adds a vsync of latency.
        if(sensorPaced){drawLatest.run();return;}
        long delay=nextDrawNanos-System.nanoTime();
        if(delay<=1_000_000L){drawLatest.run();return;}
        scheduled=true;signals.postDelayed(drawLatest,(delay+499_999)/1_000_000L);
    }
    int frameLimit(){return maxFps;}
    Surface trackingInput(){return input;}
    void select(Cube cube) {
        if (requested != cube) {
            requested = cube;
            requestRender();
        }
    }

    void stop() {
        stopped = true;rateHint.set(0);
        queueEvent(this::releaseInput);
        onPause();
        signals.removeCallbacksAndMessages(null);signalThread.quitSafely();
    }

    private void releaseInput() {
        if (stream != null) stream.setOnFrameAvailableListener(null);
        if (input != null) input.release();
        if (stream != null) stream.release();
        input = null;
        stream = null;
    }

    @Override public void onSurfaceCreated(GL10 ignored, EGLConfig config) {
        releaseInput();
        if (stopped) return;
        sampler.reset();lastFrameAt=0;
        uploaded = null;
        hasFrame = false;
        failed = false;
        newFrame.set(false);renderQueued.set(false);sampleStart=lastTimestamp=0;drawn=0;measuredFps=0;
        try {
            program = glCreateProgram();
            glAttachShader(program, compile(GL_VERTEX_SHADER, "preview.vert"));
            glAttachShader(program, compile(GL_FRAGMENT_SHADER, "preview.frag"));
            glLinkProgram(program);
            int[] status = new int[1];
            glGetProgramiv(program, GL_LINK_STATUS, status, 0);
            if (status[0] == 0) throw new IllegalStateException(glGetProgramInfoLog(program));
            glUseProgram(program);
            matrixLocation = glGetUniformLocation(program, "cameraTransform");
            edgeLocation=glGetUniformLocation(program,"edge");
            shaperLocation=glGetUniformLocation(program,"useShaper");
            glUniform1i(glGetUniformLocation(program, "cameraImage"), 0);
            glUniform1i(glGetUniformLocation(program, "shaper"), 1);
            glUniform1i(glGetUniformLocation(program, "colorGrid"), 2);
            glGenTextures(3, textures, 0);
            bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GL_LINEAR);
            stream = new SurfaceTexture(textures[0]);
            stream.setDefaultBufferSize(sourceSize.getWidth(), sourceSize.getHeight());
            stream.setOnFrameAvailableListener(frame -> {
                if(stopped)return;
                newFrame.set(true);
                scheduleFrame();
            }, signals);
            input = new Surface(stream);
            upload(requested);
            final Surface ready = input;
            main.post(() -> { if (!stopped) listener.inputReady(this, ready); });
        } catch (Exception | OutOfMemoryError e) { report(e); }
    }

    private int compile(int type, String asset) throws IOException {
        StringBuilder code = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getContext().getAssets().open(asset), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) code.append(line).append('\n');
        }
        int shader = glCreateShader(type);
        glShaderSource(shader, code.toString());
        glCompileShader(shader);
        int[] status = new int[1];
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException(glGetShaderInfoLog(shader));
        return shader;
    }

    private void bind(int unit, int target, int filter) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(target, textures[unit]);
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        if (target == GL_TEXTURE_3D) glTexParameteri(target, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
    }

    private static FloatBuffer buffer(float[] values) {
        FloatBuffer b = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(values);
        b.position(0);
        return b;
    }

    private void upload(Cube cube) {
        bind(1, GL_TEXTURE_2D, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB32F, cube==null?1:256, 1, 0, GL_RGB, GL_FLOAT,
                     cube==null?null:buffer(cube.previewShaper()));
        bind(2, GL_TEXTURE_3D, GL_LINEAR);
        int edge=cube==null?0:cube.edge;
        int n=Math.max(1,edge);
        glTexImage3D(GL_TEXTURE_3D, 0, GL_RGB16F, n, n, n, 0, GL_RGB, GL_FLOAT,
                     cube==null || cube.rgb==null?null:buffer(cube.rgb));
        glUniform1i(edgeLocation,edge);
        glUniform1i(shaperLocation,cube==null || cube.simpleGrid ? 0 : 1);
        glActiveTexture(GL_TEXTURE0);
        int error = glGetError();
        if (error != GL_NO_ERROR) throw new IllegalStateException("OpenGL " + Integer.toHexString(error));
        uploaded = cube;
    }

    @Override public void onSurfaceChanged(GL10 ignored, int width, int height) {
        this.width=width;this.height=height;
        glViewport(0, 0, width, height);
    }

    @Override public void onDrawFrame(GL10 ignored) {
        if (stopped || failed || stream == null) return;
        try {
            renderQueued.set(false);
            boolean updated=newFrame.getAndSet(false);
            if (updated) {
                stream.updateTexImage();
                stream.getTransformMatrix(transform);
                hasFrame = true;
            }
            Cube cube = requested;
            if (uploaded != cube) upload(cube);
            if (!hasFrame) { glClear(GL_COLOR_BUFFER_BIT); return; }
            sampler.draw(transform,matrixLocation,edgeLocation,shaperLocation,width,height,cube);
            glUniformMatrix4fv(matrixLocation, 1, false, transform, 0);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            long stamp=stream.getTimestamp();
            if(updated && stamp!=lastTimestamp){
                lastTimestamp=stamp;
                long now=android.os.SystemClock.elapsedRealtime();
                lastFrameAt=now;
                LongConsumer callback=nextFrame;
                if(callback!=null){
                    nextFrame=null;
                    main.post(()->{if(!stopped)callback.accept(now);});
                }
                if(sampleStart==0){sampleStart=now;drawn=0;}
                else{
                    drawn++;
                    if(now-sampleStart>=1500){measuredFps=drawn*1000f/(now-sampleStart);sampleStart=now;drawn=0;}
                }
            }
        } catch (RuntimeException | OutOfMemoryError e) { report(e); }
    }

    private void report(Throwable e) {
        failed = true;
        android.util.Log.w("ChromaCamera", "Live LUT preview", e);
        main.post(() -> { if (!stopped) listener.failed(this, CameraEngine.reason(e)); });
    }
}
