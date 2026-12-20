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

/** 每 20 秒拉取云端实时车辆数据并更新目标站超级岛。 */
public class ReminderService extends Service {
 public static final String ACTION_START="org.chelaileopen.app.action.REMIND_START",ACTION_STOP="org.chelaileopen.app.action.REMIND_STOP";
 public static final String EXTRA_LINE_ID="lineId",EXTRA_LINE_NAME="lineName",EXTRA_DIRECTION="direction",EXTRA_STATION_ORDER="stationOrder",EXTRA_STATION_NAME="stationName",EXTRA_ADVANCE="advance",EXTRA_CITY_ID="cityId",EXTRA_KIND="kind";
 public static final String KIND_BOARD="board",KIND_ALIGHT="alight";private static final String CHANNEL_ONGOING="reminder_ongoing",CHANNEL_ALERT="reminder_alert";private static final int ONGOING_ID=1001,ALERT_ID=1002;private static final long POLL_INTERVAL_MS=20000L;
 private volatile boolean running,arrivalAlerted;private Thread worker;private String lineId="",lineName="",stationName="",cityId="241",kind=KIND_BOARD;private int direction,stationOrder,advance;
 @Override public void onCreate(){super.onCreate();createChannels();}
 private void createChannels(){if(Build.VERSION.SDK_INT<26)return;NotificationManager nm=getSystemService(NotificationManager.class);if(nm==null)return;NotificationChannel o=new NotificationChannel(CHANNEL_ONGOING,"到站监控",NotificationManager.IMPORTANCE_LOW);o.setDescription("正在监控公交车辆");o.setShowBadge(false);nm.createNotificationChannel(o);NotificationChannel a=new NotificationChannel(CHANNEL_ALERT,"到站提醒",NotificationManager.IMPORTANCE_HIGH);a.setDescription("公交到站提醒");a.enableVibration(true);nm.createNotificationChannel(a);}
 @Override public int onStartCommand(Intent i,int flags,int id){if(i==null||ACTION_STOP.equals(i.getAction())||IslandHelper.ACTION_STOP.equals(i.getAction())){stopSelf();return START_NOT_STICKY;}lineId=i.getStringExtra(EXTRA_LINE_ID);lineName=i.getStringExtra(EXTRA_LINE_NAME);stationName=i.getStringExtra(EXTRA_STATION_NAME);cityId=i.getStringExtra(EXTRA_CITY_ID);direction=i.getIntExtra(EXTRA_DIRECTION,0);stationOrder=i.getIntExtra(EXTRA_STATION_ORDER,0);advance=i.getIntExtra(EXTRA_ADVANCE,1);kind=i.getStringExtra(EXTRA_KIND);if(kind==null||kind.isEmpty())kind=KIND_BOARD;if(lineId==null||lineId.isEmpty()||stationOrder<=0){stopSelf();return START_NOT_STICKY;}startOngoing();startLoop();return START_STICKY;}
 private void startOngoing(){Intent open=new Intent(this,MainActivity.class);PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Intent stop=new Intent(this,ReminderService.class);stop.setAction(ACTION_STOP);PendingIntent sp=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);String text=KIND_ALIGHT.equals(kind)?"下车 · "+stationName:"到站 · "+stationName;Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ONGOING):new Notification.Builder(this);b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle(lineName+" 监控中").setContentText(text).setContentIntent(pi).setOngoing(true).addAction(new Notification.Action.Builder(null,"停止",sp).build());if(Build.VERSION.SDK_INT>=29)startForeground(ONGOING_ID,b.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(ONGOING_ID,b.build());}
 private void startLoop(){running=true;if(worker!=null)worker.interrupt();worker=new Thread(()->{int failures=0;while(running){try{App a=App.get();Api api=new Api(a.prefs.getString("userId","browser_reminder"),cityId,a.lat(),a.lng());Models.Detail d=api.lineDetail(lineId,lineName==null?"":lineName,direction,"","","",stationOrder,cityId);failures=0;if(d!=null)checkAndAlert(d);}catch(Exception e){failures++;}try{Thread.sleep(failures>3?60000L:POLL_INTERVAL_MS);}catch(InterruptedException e){return;}}},"reminder-loop");worker.start();}
 private int distanceToTarget(Models.Bus bus,Models.Detail detail){Models.Stop target=detail.findStop(stationOrder);if(target==null||bus==null||bus.lat==0||bus.lng==0)return -1;double lat=target.bestLat(),lng=target.bestLng();if(lat==0||lng==0)return -1;int m=org.chelaileopen.app.core.Geo.distance(bus.lat,bus.lng,lat,lng);return m>0?m:-1;}
 private String distanceLabel(int m){return m<0?"":"距目的地 · "+(m>=1000?String.format(java.util.Locale.US,"%.1f km",m/1000.0):m+" m");}
 private boolean checkAndAlert(Models.Detail d){Models.Bus first=null,second=null;int firstLeft=Integer.MAX_VALUE,secondLeft=Integer.MAX_VALUE;for(Models.Bus b:d.buses){if(b.order<=0||b.order>stationOrder)continue;int left=stationOrder-b.order;if(left<firstLeft){second=first;secondLeft=firstLeft;first=b;firstLeft=left;}else if(left<secondLeft){second=b;secondLeft=left;}}if(first==null)return false;boolean alight=KIND_ALIGHT.equals(kind);String firstCount=firstLeft<=0?"马上抵达":("还有"+firstLeft+"站");int d1=distanceToTarget(first,d),d2=distanceToTarget(second,d);String firstDistance=distanceLabel(d1);String secondCount=second==null?"暂无下一辆":(secondLeft<=0?"马上抵达":"还有"+secondLeft+"站");String secondDistance=distanceLabel(d2);String updated=new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(new java.util.Date());String title=lineName+(alight?" 下车":" 到站");String body=firstCount+" · "+stationName;String hintSub=firstDistance.isEmpty()?"更新 "+updated:firstDistance;String hintSubContent=second==null?"":"下一辆 · "+secondDistance;IslandHelper.notifyArrival(this,IslandHelper.ID_ARRIVAL,title,body,stationName,firstCount,firstCount,hintSub,second==null?"":"下一辆 · "+secondCount,hintSubContent,0L,"停止");if(firstLeft<=advance&&!arrivalAlerted){arrivalAlerted=true;alertPlain(title,body);}return true;}
 private void alertPlain(String title,String text){Intent open=new Intent(this,MainActivity.class);PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL_ALERT):new Notification.Builder(this);b.setSmallIcon(R.drawable.ic_stat_bus).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).setDefaults(Notification.DEFAULT_ALL);NotificationManager nm=getSystemService(NotificationManager.class);if(nm!=null)nm.notify(ALERT_ID,b.build());}
 public static class StopReceiver extends BroadcastReceiver{@Override public void onReceive(Context c,Intent i){String a=i==null?null:i.getAction();IslandHelper.cancel(c,IslandHelper.ID_ARRIVAL);IslandHelper.cancel(c,IslandHelper.ID_TEST);if(!IslandHelper.ACTION_DISMISS.equals(a))c.stopService(new Intent(c,ReminderService.class));}}
 @Override public void onDestroy(){running=false;if(worker!=null)worker.interrupt();super.onDestroy();}@Override public IBinder onBind(Intent i){return null;}
}
