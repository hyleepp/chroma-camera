package dev.local.fieldcamera;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

public final class SaveService extends Service {
    private SaveQueue queue;
    private int lastStart;
    @Override public void onCreate(){
        super.onCreate();queue=SaveQueue.get(this);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("photo_export","保存照片",NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        lastStart=startId;
        Notification note=new Notification.Builder(this,"photo_export")
                .setSmallIcon(R.drawable.chroma_iris_mono).setContentTitle("正在保存照片")
                .setOnlyAlertOnce(true).setOngoing(true).build();
        try{startForeground(1,note);}
        catch(RuntimeException e){
            android.util.Log.w("ChromaSave","Unable to promote export service",e);
            stopSelf(startId);return START_NOT_STICKY;
        }
        queue.service=this;stopWhenEmpty();return START_NOT_STICKY;
    }
    void stopWhenEmpty(){if(queue.photos==0 && stopSelfResult(lastStart))stopForeground(STOP_FOREGROUND_REMOVE);}
    @Override public void onTimeout(int startId,int fgsType){stopSelf(startId);}
    @Override public void onDestroy(){if(queue.service==this)queue.service=null;super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
