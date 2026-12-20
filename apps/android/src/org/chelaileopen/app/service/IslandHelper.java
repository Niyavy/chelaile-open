package org.chelaileopen.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;

import org.chelaileopen.app.MainActivity;
import org.chelaileopen.app.R;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 小米超级岛（HyperOS 焦点通知）协议封装，纯 Java、零依赖。
 *
 * 超级岛不是特殊 API：只是在普通通知的 extras 里写入
 *   miui.focus.param  → 符合 HyperOS 协议的 param_v2 JSON
 *   miui.focus.pics   → 图标 Bundle（放 miui.focus.pics 子 Bundle 里）
 * 系统识别后就会把这条通知显示成超级岛 / 焦点通知。
 *
 * 增强通道（IslandBypass）：发前临时断 XMSF 网络再发，与 Nexio 的 withShizukuBypass 等价；
 * Root 优先，Shizuku 可选；都没有时直接 notify。
 */
public final class IslandHelper {
    private IslandHelper() {
    }

    public static final String CHANNEL_ID = "reminder_island";
    /** 到站提醒的超级岛通知 ID（与普通提醒 1002 区分） */
    public static final int ID_ARRIVAL = 1010;
    public static final int ID_TEST = 5000;

    /** 运营场景标识（官方字段 business）。自定义值，不占用课程类应用的 course_reminder */
    static final String BUSINESS_TAG = "bus_arrival";

    /** 保证多次更新不乱序 */
    private static final AtomicLong SEQUENCE = new AtomicLong(System.currentTimeMillis() / 1000L);

    public static final String ACTION_STOP = "org.chelaileopen.app.action.REMIND_STOP";
    public static final String ACTION_DISMISS = "org.chelaileopen.app.action.ISLAND_DISMISS";

    private static final String PREFS = "chelaile";
    private static final String KEY_BYPASS = "island_bypass";

    /** 停止提醒的 PendingIntent：用 getBroadcast + ReminderService 的静态接收器 */
    public static PendingIntent stopPendingIntent(Context ctx) {
        Intent stop = new Intent(ACTION_STOP);
        stop.setPackage(ctx.getPackageName());
        return PendingIntent.getBroadcast(ctx, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 超级岛能力检测：读取 HyperOS 系统属性 persist.sys.feature.island */
    public static boolean isSupported() {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Object r = c.getMethod("getBoolean", String.class, boolean.class)
                    .invoke(null, "persist.sys.feature.island", false);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 渠道：高优先级 + 允许绕过勿扰，否则开勿扰时超级岛会被一并屏蔽 */
    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "到站提醒（超级岛）", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("车辆即将到站时以超级岛 / 焦点通知展示");
        ch.enableVibration(true);
        ch.setShowBadge(true);
        try {
            ch.setBypassDnd(true);
        } catch (Exception ignored) {
        }
        nm.createNotificationChannel(ch);
    }

    /** 增强通道状态文字（设置页用） */
    public static String bypassStatusText() {
        if (IslandBypass.rootAvailable()) return "Root 通道（可用）";
        int st = IslandBypass.state();
        if (st == IslandBypass.STATE_AUTHORIZED) return "Shizuku 已授权";
        if (st == IslandBypass.STATE_RUNNING) return "Shizuku 在运行但未授权";
        if (IslandBypass.shizukuInstalled()) return "未检测到 Root，且 Shizuku 版本不兼容（需 Root 或官方版）";
        return "未检测到 Root 或 Shizuku";
    }

    public static boolean isBypassAvailable() {
        return IslandBypass.canBypass();
    }

    public static boolean isBypassEnabled(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getBoolean(KEY_BYPASS, true);
    }

    public static void setBypassEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_BYPASS, enabled).apply();
    }

    public static void requestBypassPermission(android.app.Activity activity) {
        IslandBypass.requestPermission(activity, null);
    }

    /**
     * 发送一条超级岛到站提醒（同步）。无 Root 且无 Shizuku 时等价于普通 notify。
     *
     * @param whenMillis 倒计时目标时刻（毫秒时间戳）；<=0 表示不显示倒计时
     * @param actionTitle 展开态动作按钮文案（如「停止提醒」），null 则不显示按钮
     */
    public static void notifyArrival(
            Context ctx,
            int notificationId,
            String title,
            String content,
            String islandLeft,
            String islandRight,
            String hintTitle,
            String hintContent,
            String hintSubTitle,
            String hintSubContent,
            long whenMillis,
            String actionTitle
    ) {
        ensureChannel(ctx);
        boolean supported = isSupported();
        IslandLog.d("notifyArrival id=" + notificationId + " supported=" + supported
                + " shizuku=" + IslandBypass.state() + " bypassEnabled=" + isBypassEnabled(ctx));

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, notificationId, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_stat_bus)
                .setContentTitle(title)
                .setContentText(content)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setContentIntent(pi)
                .setAutoCancel(true);

        if (supported) {
            String params = buildArrivalParams(ctx, title, content, islandLeft, islandRight,
                    hintTitle, hintContent, hintSubTitle, hintSubContent, whenMillis, actionTitle);
            if (params != null) {
                // 与 Nexio 一致：图标放在 miui.focus.pics 子 Bundle 里，不是直接平铺进 extras
                Bundle pics = new Bundle();
                Icon icon = Icon.createWithResource(ctx, R.drawable.ic_stat_bus);
                pics.putParcelable("miui.focus.pic_app_icon", icon);
                pics.putParcelable("miui.focus.pic_app_icon_dark", icon);
                pics.putParcelable("miui.focus.pic_small", icon);
                pics.putParcelable("miui.focus.pic_small_dark", icon);
                Bundle wrap = new Bundle();
                wrap.putBundle("miui.focus.pics", pics);
                b.addExtras(wrap);
                Notification n = b.build();
                n.extras.putString("miui.focus.param", params);
                send(ctx, notificationId, n);
                return;
            }
        }
        Notification n = b.build();
        n.defaults |= Notification.DEFAULT_ALL;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(notificationId, n);
    }

    /** 协议 JSON 构造（与 Nexio IslandNotificationHelper.buildIslandParamsJson 同构，改为公交语义） */
    private static String buildArrivalParams(
            Context ctx,
            String title,
            String content,
            String islandLeft,
            String islandRight,
            String hintTitle,
            String hintContent,
            String hintSubTitle,
            String hintSubContent,
            long whenMillis,
            String actionTitle
    ) {
        long now = System.currentTimeMillis();
        boolean counting = whenMillis > now;
        try {
            JSONObject v2 = new JSONObject();
            v2.put("business", BUSINESS_TAG);
            v2.put("protocol", 1);
            // 倒计时态允许弹悬浮窗；一次性提醒不反复弹
            v2.put("enableFloat", counting);
            v2.put("updatable", true);
            v2.put("outEffectSrc", "");
            v2.put("reopen", "reopen");
            v2.put("sequence", SEQUENCE.incrementAndGet());
            v2.put("aodTitle", islandLeft == null ? "" : islandLeft);

            JSONObject base = new JSONObject();
            base.put("type", 2);
            base.put("title", title);
            base.put("content", content);
            base.put("subTitle", "");
            base.put("extraTitle", "");
            base.put("specialTitle", "");
            base.put("subContent", "");
            base.put("picFunction", "");
            base.put("showDivider", true);
            base.put("showContentDivider", false);
            base.put("colorTitle", "#111111");
            base.put("colorTitleDark", "#ffffff");
            base.put("colorContent", "#333333");
            base.put("colorContentDark", "#cccccc");
            v2.put("baseInfo", base);

            JSONObject pic = new JSONObject();
            pic.put("type", 1);
            pic.put("pic", "");
            v2.put("picInfo", pic);

            JSONObject timer = new JSONObject();
            if (counting) {
                timer.put("timerType", -1);
                timer.put("timerWhen", whenMillis);
                timer.put("timerTotal", 0L);
                timer.put("timerSystemCurrent", now);
            } else {
                timer.put("timerType", 0);
                timer.put("timerWhen", 0);
                timer.put("timerTotal", 0);
                timer.put("timerSystemCurrent", 0);
            }

            JSONObject hint = new JSONObject();
            hint.put("type", 2);
            hint.put("content", hintContent == null ? "" : hintContent);
            hint.put("title", hintTitle == null ? "" : hintTitle);
            hint.put("timerInfo", timer);
            hint.put("subContent", hintSubContent == null ? "" : hintSubContent);
            hint.put("subTitle", hintSubTitle == null ? "" : hintSubTitle);
            hint.put("colorContent", "#666666");
            hint.put("colorContentDark", "#aaaaaa");
            hint.put("colorTitle", "#222222");
            hint.put("colorTitleDark", "#eeeeee");
            hint.put("colorSubContent", "#666666");
            hint.put("colorSubContentDark", "#aaaaaa");
            hint.put("colorSubTitle", "#222222");
            hint.put("colorSubTitleDark", "#eeeeee");
            if (actionTitle != null) {
                JSONObject action = new JSONObject();
                action.put("actionTitle", actionTitle);
                // 2 = 发送广播；广播由 ReminderService 静态接收器处理
                action.put("actionIntentType", 2);
                action.put("actionIntent",
                        "intent:#Intent;action=" + ACTION_STOP +
                                ";component=" + ctx.getPackageName() + "/.service.ReminderService%24StopReceiver;end");
                hint.put("actionInfo", action);
            }
            v2.put("hintInfo", hint);

            JSONObject island = new JSONObject();
            island.put("islandProperty", 1);
            island.put("islandTimeout", 600);

            JSONObject big = new JSONObject();
            big.put("templateNo", 2);

            JSONObject left = new JSONObject();
            left.put("type", 1);
            JSONObject leftText = new JSONObject();
            leftText.put("title", islandLeft == null ? "" : islandLeft);
            leftText.put("content", "");
            leftText.put("showHighlightColor", false);
            leftText.put("narrowFont", false);
            left.put("textInfo", leftText);
            big.put("imageTextInfoLeft", left);

            if (counting) {
                JSONObject digit = new JSONObject();
                digit.put("content", islandRight == null ? "即将到站" : islandRight);
                digit.put("showHighlightColor", false);
                digit.put("timerInfo", timer);
                big.put("sameWidthDigitInfo", digit);
                JSONObject t = new JSONObject();
                t.put("frontTitle", "");
                t.put("title", "");
                t.put("content", "");
                t.put("showHighlightColor", false);
                t.put("narrowFont", false);
                big.put("textInfo", t);
            } else {
                JSONObject t = new JSONObject();
                t.put("frontTitle", "");
                t.put("title", islandRight == null ? "" : islandRight);
                t.put("content", "");
                t.put("showHighlightColor", false);
                t.put("narrowFont", false);
                big.put("textInfo", t);
            }
            island.put("bigIslandArea", big);

            JSONObject small = new JSONObject();
            JSONObject sp = new JSONObject();
            sp.put("type", 1);
            sp.put("pic", "miui.focus.pic_small");
            sp.put("picDark", "miui.focus.pic_small_dark");
            small.put("picInfo", sp);
            island.put("smallIslandArea", small);

            v2.put("param_island", island);

            JSONObject json = new JSONObject();
            json.put("param_v2", v2);
            return json.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 发通知：有增强通道就临时断 XMSF 网络再发（Nexio 的 withShizukuBypass），否则直接 notify。
     * 关闭 bypass（prefs: island_bypass=false）时总是直接发，方便对比测试。
     */
    private static void send(Context ctx, int id, Notification n) {
        if (isBypassEnabled(ctx) && IslandBypass.canBypass()) {
            boolean ok = IslandBypass.toggleXmsf(ctx, false);
            IslandLog.d("send id=" + id + " xmsfOff=" + ok);
            if (ok) {
                try {
                    direct(ctx, id, n);
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {
                    }
                } finally {
                    boolean restored = IslandBypass.toggleXmsf(ctx, true);
                    IslandLog.d("send id=" + id + " xmsfRestore=" + restored);
                }
                return;
            }
        }
        direct(ctx, id, n);
    }

    static void direct(Context ctx, int id, Notification n) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(id, n);
    }

    public static void cancel(Context ctx, int id) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
    }

    /** 测试入口：发一条 70 秒后“到站”的超级岛，验证系统是否接受 */
    public static void sendTestNotification(Context ctx) {
        long target = System.currentTimeMillis() + 70_000L;
        String time = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(target));
        notifyArrival(ctx, ID_TEST,
                "测试线路 到站提醒",
                "还有 3 站 · 预计 " + time + " 到站",
                "测试线路",
                "还有 3 站",
                "3 站后到站",
                "预计 " + time,
                "测试站点",
                "超级岛协议测试",
                target,
                "停止提醒");
    }
}
