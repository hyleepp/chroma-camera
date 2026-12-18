package dev.local.fieldcamera;

import android.content.Context;
import android.hardware.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.*;

final class Grip implements SensorEventListener {
    interface Turn {void turn(float steps);}
    private final SensorManager manager;
    private final Turn listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private boolean listening,scheduled;
    private long lastSample,nextUpdate,ignoreThrough;
    private float pending;
    private int direction;

    Grip(Context ctx,Turn listener){manager=ctx.getSystemService(SensorManager.class);this.listener=listener;}

    void enable(boolean enabled){
        if(!enabled){
            if(listening)manager.unregisterListener(this);
            listening=false;clearMotion();
            return;
        }
        if(listening||manager==null)return;
        List<Sensor> candidates=new ArrayList<>();
        for(Sensor s:manager.getSensorList(Sensor.TYPE_ALL))
            if(s.getType()==33171136||s.getName().toLowerCase(Locale.ROOT).contains("mt350"))candidates.add(s);
        candidates.sort((a,b)->Boolean.compare(a.isWakeUpSensor(),b.isWakeUpSensor()));
        for(Sensor s:candidates)try{
            if(manager.registerListener(this,s,SensorManager.SENSOR_DELAY_GAME)){listening=true;return;}
        }catch(RuntimeException ignored){}
    }

    private final Runnable apply=new Runnable(){
        public void run(){
            scheduled=false;
            float steps=pending;pending=0;
            nextUpdate=SystemClock.uptimeMillis()+33;
            if(listening && steps!=0)listener.turn(steps);
        }
    };

    public void onAccuracyChanged(Sensor s,int a){}
    public void onSensorChanged(SensorEvent e){
        if(e.values.length!=0 && e.timestamp>ignoreThrough)sample(e.timestamp,e.values[0]);
    }
    void clearMotion(){
        main.removeCallbacks(apply);scheduled=false;lastSample=0;nextUpdate=0;pending=0;direction=0;
        ignoreThrough=SystemClock.elapsedRealtimeNanos();
    }
    void sample(long timestamp,float x){
        if(!listening||!Float.isFinite(x)||x==0||timestamp<=lastSample)return;
        int sign=x>0?1:-1;
        if(sign!=direction && scheduled){
            // Apply motion up to the reversal before the return stroke, including at a hard stop.
            main.removeCallbacks(apply);apply.run();
            if(!listening)return;
        }
        // This vendor sensor's signed magnitude has no published angular unit.
        // Preserve the previous speed, integrating elapsed time across dense reports.
        float steps=sign==direction?Math.min(1f,(timestamp-lastSample)/65_000_000f):1f;
        lastSample=timestamp;direction=sign;pending+=sign*steps;
        if(!scheduled){
            scheduled=true;main.postAtTime(apply,Math.max(SystemClock.uptimeMillis(),nextUpdate));
        }
    }
}
