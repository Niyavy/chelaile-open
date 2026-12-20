package org.chelaileopen.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import org.chelaileopen.app.App;
import org.chelaileopen.app.MainActivity;
import org.chelaileopen.app.R;
import org.chelaileopen.app.core.Api;
import org.chelaileopen.app.core.Models;

/** 到站提醒监控服务：每 20 秒轮询并更新目标站剩余站数。 */
public class ReminderService extends Service {
    public static final String ACTION_START = "org.chelaileopen.app.action.REMIND_START";
    public static final String ACTION_STOP = "org.chelaileopen.app.action.REMIND_STOP";
    public static final String EXTRA_LINE_ID = "lineId", EXTRA_LINE_NAME = "lineName", EXTRA_DIRECTION = "direction";
    public static final String EXTRA_STATION_ORDER = "stationOrder", EXTRA_STATION_NAME = "stationName";
    public static final String EXTRA_ADVANCE = "advance", EXTRA_CITY_ID = "cityId", EXTRA_KIND = "kind";
    public static final String KIND_BOARD = "board", KIND_ALIGHT = "alight";
    private static final String CHANNEL_ONGOING = "reminder_ongoing", CHANNEL_ALERT = "reminder_alert";
    private static final int ONGOING_ID = 1001, ALERT_ID = 1002;
    private volatile boolean running, arrivalAlerted;
    private Thread worker;
    private String lineId="", lineName="", stationName="", cityId="241", kind=KIND_BOARD;
    private int direction, stationOrder, advance;

    @Override public void onCreate() { super.onCreate(); createChannels(); }
    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm=getSystemService(NotificationManager.class); if(nm==null)return;
        NotificationChannel ongoing=new NotificationChannel(CHANNEL_ONGOING,"到站提醒（监控中）",NotificationManager.IMPORTANCE_LOW);
        ongoing.setDescription("正在监控公交车辆的位置"); ongoing.setShowBadge(false); nm.createNotificationChannel(ongoing);
        NotificationChannel alert=new NotificationChannel(CHANNEL_ALERT,"到站提醒（响铃）",NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("车辆即将到站时提醒你"); alert.enableVibration(true); nm.createNotificationChannel(alert);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null||ACTION_STOP.equals(intent.getAction())||IslandHelper.ACTION_STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        lineId=intent.getStringExtra(EXTRA_LINE_ID); lineName=intent.getStringExtra(EXTRA_LINE_NAME); stationName=intent.getStringExtra(EXTRA_STATION_NAME);
        cityId=intent.getStringExtra(EXTRA_CITY_ID); direction=intent.getIntExtra(EXTRA_DIRECTION,0); stationOrder=intent.getIntExtra(EXTRA_STATION_ORDER,0);
        advance=intent.getIntExtra(EXTRA_ADVANCE,1); kind=intent.getStringExtra(EXTRA_KIND); if(kind==null||kind.isEmpty())kind=KIND_BOARD;
        if(lineId==null||lineId.isEmpty()||stationOrder<=0){stopSelf();return START_NOT_STICKY;} startOngoing(); startLoop(); return START_STICKY;
    }
    private void startOngoing() {
        Intent open=new Intent(this,MainActivity.class); PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop=new Intent(this,ReminderService.class); stop.setAction(ACTION_STOP); PendingIntent stopPi=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        String text=KIND_ALIGHT.equals(kind)?"准备在「"+stationName+"」下车 · 提前 "+advance+" 站提醒":(advance<=0?"车辆到站时提醒你 · 「"+stationName+"」":"到「"+stationName+"」前 "+advance+" 站提醒");
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ONGOING):new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle("正在监控 "+lineName).setContentText(text).setContentIntent(pi).setOngoing(true).addAction(new Notification.Action.Builder(null,"停止提醒",stopPi).build());
        if(Build.VERSION.SDK_INT>=29)startForeground(ONGOING_ID,b.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(ONGOING_ID,b.build());
    }
    private void startLoop() {
        running=true;if(worker!=null)worker.interrupt();worker=new Thread(()->{int failures=0;while(running){try{App app=App.get();Api api=new Api(app.prefs.getString("userId","browser_reminder"),cityId,app.lat(),app.lng());Models.Detail d=api.lineDetail(lineId,lineName==null?"":lineName,direction,"","","",stationOrder,cityId);failures=0;if(d!=null)checkAndAlert(d);}catch(Exception e){failures++;}try{Thread.sleep(failures>3?60000L:20000L);}catch(InterruptedException e){return;}}},"reminder-loop");worker.start();
    }
    private boolean checkAndAlert(Models.Detail detail) {
        int bestLeft=Integer.MAX_VALUE; for(Models.Bus bus:detail.buses){if(bus.order>0&&bus.order<=stationOrder)bestLeft=Math.min(bestLeft,stationOrder-bus.order);} if(bestLeft==Integer.MAX_VALUE)return false;
        boolean alight=KIND_ALIGHT.equals(kind); String text="还有 "+Math.max(0,bestLeft)+" 站到「"+stationName+"」";
        IslandHelper.notifyArrival(this,IslandHelper.ID_ARRIVAL,lineName+(alight?" 下车提醒":" 到站提醒"),text,stationName,"还有 "+Math.max(0,bestLeft)+" 站",text,"",stationName+(alight?" · 准备下车":" · 准备上车"),"",0L,"停止提醒");
        if(bestLeft<=advance&&!arrivalAlerted){arrivalAlerted=true;alertPlain(lineName+(alight?" 下车提醒":" 到站提醒"),text);} return true;
    }
    private void alertPlain(String title,String text){Intent open=new Intent(this,MainActivity.class);PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ALERT):new Notification.Builder(this);b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).setDefaults(Notification.DEFAULT_ALL);NotificationManager nm=getSystemService(NotificationManager.class);if(nm!=null)nm.notify(ALERT_ID,b.build());}
    public static class StopReceiver extends BroadcastReceiver {@Override public void onReceive(Context context,Intent intent){String action=intent==null?null:intent.getAction();IslandHelper.cancel(context,IslandHelper.ID_ARRIVAL);IslandHelper.cancel(context,IslandHelper.ID_TEST);if(!IslandHelper.ACTION_DISMISS.equals(action))context.stopService(new Intent(context,ReminderService.class));}}
    @Override public void onDestroy(){running=false;if(worker!=null)worker.interrupt();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
