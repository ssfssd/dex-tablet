package dev.dextablet;

import android.app.*;
import android.content.*;
import android.os.IBinder;
import java.lang.ref.WeakReference;

/** Only kept while an opted-in, user-started USB session owns the device. */
public final class ConnectionService extends Service {
    private static final String CHANNEL="usb-session";
    static final String STOP="dev.dextablet.STOP";
    private static WeakReference<MainActivity> owner=new WeakReference<>(null);
    static boolean keep(MainActivity activity){
        owner=new WeakReference<>(activity);
        try{
            activity.startForegroundService(new Intent(activity,ConnectionService.class));
            return true;
        }catch(RuntimeException failed){owner.clear();return false;}
    }
    static void end(MainActivity activity){
        if(owner.get()==activity){
            owner.clear();activity.stopService(new Intent(activity,ConnectionService.class));
        }
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        MainActivity current=owner.get();
        if(current==null||intent==null){
            stopSelf();return START_NOT_STICKY;
        }
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"갤럭시 USB 연결",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class).setAction(STOP)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification message=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("DeX Tablet 연결 유지 중")
                .setContentText("누르면 갤럭시 화면으로 돌아갑니다").setContentIntent(open).setOngoing(true)
                .setOnlyAlertOnce(true).addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(this,android.R.drawable.ic_menu_close_clear_cancel),
                        "종료 확인",stop).build()).build();
        try{startForeground(71,message);}
        catch(RuntimeException denied){current.keepFailed();stopSelf();}
        return START_NOT_STICKY;
    }
}
