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

/** 到站提醒监控服务：每 20 秒拉取一次实时车辆数据，更新超级岛。 */
public class ReminderService extends Service {
 public static final String ACTION_START="org.chelaileopen.app.action.REMIND_START",ACTION_STOP="org.chelaileopen.app.action.REMIND_STOP";
 public static final String EXTRA_LINE_ID="lineId",EXTRA_LINE_NAME="lineName",EXTRA_DIRECTION="direction",EXTRA_STATION_ORDER="stationOrder",EXTRA_STATION_NAME="stationName",EXTRA_ADVANCE="advance",EXTRA_CITY_ID="cityId",EXTRA_KIND="kind";
 public static final String KIND_BOARD="board",KIND_ALIGHT="alight"; private static final String CHANNEL_ONGOING="reminder_ongoing",CHANNEL_ALERT="reminder_alert"; private static final int ONGOING_ID=1001,ALERT_ID=1002;
 private volatile boolean running,arrivalAlerted; private Thread worker; private String lineId="",lineName="",stationName="",cityId="241",kind=KIND_BOARD; private int direction,stationOrder,advance;
 @Override public void onCreate(){super.onCreate();createChannels();}
 private void createChannels(){if(Build.VERSION.SDK_INT<26)return;NotificationManager nm=getSystemService(NotificationManager.class);if(nm==null)return;NotificationChannel o=new NotificationChannel(CHANNEL_ONGOING,"到站提醒（监控中）",NotificationManager.IMPORTANCE_LOW);o.setDescription("正在监控公交车辆的位置");o.setShowBadge(false);nm.createNotificationChannel(o);NotificationChannel a=new NotificationChannel(CHANNEL_ALERT,"到站提醒（响铃）",NotificationManager.IMPORTANCE_HIGH);a.setDescription("车辆即将到站时提醒你");a.enableVibration(true);nm.createNotificationChannel(a);}
 @Override public int onStartCommand(Intent i,int flags,int id){if(i==null||ACTION_STOP.equals(i.getAction())||IslandHelper.ACTION_STOP.equals(i.getAction())){stopSelf();return START_NOT_STICKY;}lineId=i.getStringExtra(EXTRA_LINE_ID);lineName=i.getStringExtra(EXTRA_LINE_NAME);stationName=i.getStringExtra(EXTRA_STATION_NAME);cityId=i.getStringExtra(EXTRA_CITY_ID);direction=i.getIntExtra(EXTRA_DIRECTION,0);stationOrder=i.getIntExtra(EXTRA_STATION_ORDER,0);advance=i.getIntExtra(EXTRA_ADVANCE,1);kind=i.getStringExtra(EXTRA_KIND);if(kind==null||kind.isEmpty())kind=KIND_BOARD;if(lineId==null||lineId.isEmpty()||stationOrder<=0){stopSelf();return START_NOT_STICKY;}startOngoing();startLoop();return START_STICKY;}
 private void startOngoing(){Intent open=new Intent(this,MainActivity.class);PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Intent stop=new Intent(this,ReminderService.class);stop.setAction(ACTION_STOP);PendingIntent sp=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);String text=KIND_ALIGHT.equals(kind)?"准备在「"+stationName+"」下车 · 提前 "+advance+" 站提醒":(advance<=0?"车辆到站时提醒你 · 「"+stationName+"」":"到「"+stationName+"」前 "+advance+" 站提醒");Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ONGOING):new Notification.Builder(this);b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle("正在监控 "+lineName).setContentText(text).setContentIntent(pi).setOngoing(true).addAction(new Notification.Action.Builder(null,"停止提醒",sp).build());if(Build.VERSION.SDK_INT>=29)startForeground(ONGOING_ID,b.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(ONGOING_ID,b.build());}
 private void startLoop(){running=true;if(worker!=null)worker.interrupt();worker=new Thread(()->{int failures=0;while(running){try{App a=App.get();Api api=new Api(a.prefs.getString("userId","browser_reminder"),cityId,a.lat(),a.lng());Models.Detail d=api.lineDetail(lineId,lineName==null?"":lineName,direction,"","","",stationOrder,cityId);failures=0;if(d!=null)checkAndAlert(d);}catch(Exception e){failures++;}try{Thread.sleep(failures>3?60000L:20000L);}catch(InterruptedException e){return;}}},"reminder-loop");worker.start();}
 private boolean checkAndAlert(Models.Detail d){int left=Integer.MAX_VALUE;Models.Bus selected=null;for(Models.Bus b:d.buses)if(b.order>0&&b.order<=stationOrder&&stationOrder-b.order<left){left=stationOrder-b.order;selected=b;}if(selected==null)return false;boolean alight=KIND_ALIGHT.equals(kind);String text="还有 "+Math.max(0,left)+" 站到「"+stationName+"」";String distance="";Models.Stop target=d.findStop(stationOrder);if(target!=null&&selected.lat!=0&&selected.lng!=0){double lat=target.bestLat(),lng=target.bestLng();if(lat!=0&&lng!=0){int meters=org.chelaileopen.app.core.Geo.distance(selected.lat,selected.lng,lat,lng);if(meters>0)distance=meters>=1000?String.format(java.util.Locale.US,"车辆距目标站约 %.1f 公里",meters/1000.0):"车辆距目标站约 "+meters+" 米";}}String updated=new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(new java.util.Date());IslandHelper.notifyArrival(this,IslandHelper.ID_ARRIVAL,lineName+(alight?" 下车提醒":" 到站提醒"),text,stationName,"还有 "+Math.max(0,left)+" 站",text,distance,stationName+(alight?" · 准备下车":" · 准备上车"),"云端实时更新 · "+updated,0L,"停止提醒");if(left<=advance&&!arrivalAlerted){arrivalAlerted=true;alertPlain(lineName+(alight?" 下车提醒":" 到站提醒"),text);}return true;}
 private void alertPlain(String title,String text){Intent open=new Intent(this,MainActivity.class);PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ALERT):new Notification.Builder(this);b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).setDefaults(Notification.DEFAULT_ALL);NotificationManager nm=getSystemService(NotificationManager.class);if(nm!=null)nm.notify(ALERT_ID,b.build());}
 public static class StopReceiver extends BroadcastReceiver{@Override public void onReceive(Context c,Intent i){String a=i==null?null:i.getAction();IslandHelper.cancel(c,IslandHelper.ID_ARRIVAL);IslandHelper.cancel(c,IslandHelper.ID_TEST);if(!IslandHelper.ACTION_DISMISS.equals(a))c.stopService(new Intent(c,ReminderService.class));}}
 @Override public void onDestroy(){running=false;if(worker!=null)worker.interrupt();super.onDestroy();}@Override public IBinder onBind(Intent i){return null;}
}
