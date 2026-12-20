package org.chelaileopen.app.service;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.lang.reflect.Method;

/**
 * 可选的 Shizuku 增强：发超级岛通知前临时断掉 com.xiaomi.xmsf 的网络，
 * 与 Nexio 的 withShizukuBypass 等价。
 *
 * 全部走反射，不依赖 Shizuku SDK 的编译期类；没装 Shizuku / 没授权时
 * isAvailable() 返回 false，调用方直接 notify 即可。
 */
public final class IslandBypass {
    private IslandBypass() {
    }

    /** 进程内初始化一次：触发 Shizuku 类加载，后续 pingBinder 才有机会拿到并有 binder 回调 */
    public static void init(Context ctx) {
        try {
            Class.forName("rikka.shizuku.Shizuku");
            Class.forName("rikka.shizuku.ShizukuProvider");
        } catch (Throwable ignored) {
        }
    }

    private static final String XMSF_PACKAGE = "com.xiaomi.xmsf";
    private static final int FIREWALL_CHAIN_OEM_DENY = 9;

    public static final int STATE_UNSUPPORTED = 0;   // 未装 Shizuku / 类不在
    public static final int STATE_RUNNING = 1;       // 服务在跑但未授权
    public static final int STATE_AUTHORIZED = 2;    // 在跑且已授权

    /** Shizuku 状态：用于设置页诊断与条件分支 */
    public static int state() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object pong = shizuku.getMethod("pingBinder").invoke(null);
            if (!Boolean.TRUE.equals(pong)) return STATE_UNSUPPORTED;
            Object perm = shizuku.getMethod("checkSelfPermission").invoke(null);
            return (perm instanceof Integer && ((Integer) perm) == PackageManager.PERMISSION_GRANTED)
                    ? STATE_AUTHORIZED : STATE_RUNNING;
        } catch (Throwable t) {
            return STATE_UNSUPPORTED;
        }
    }

    public static boolean isAvailable() {
        return state() == STATE_AUTHORIZED;
    }

    /** 请求授权（需 Activity 上下文；onResult 在主线程回调） */
    public static void requestPermission(android.app.Activity activity, Runnable onDone) {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object perm = shizuku.getMethod("checkSelfPermission").invoke(null);
            if (perm instanceof Integer && ((Integer) perm) == PackageManager.PERMISSION_GRANTED) {
                if (onDone != null) onDone.run();
                return;
            }
            shizuku.getMethod("requestPermission", int.class).invoke(null, 1001);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 用 Shizuku 以 shell 身份改 XMSF 的防火墙规则：
     * 获取 connectivity binder → asInterface → setFirewallChainEnabled(9, true) →
     * setUidFirewallRule(9, uid, enabled ? ALLOW(0) : DENY(2))。
     */
    public static boolean toggleXmsf(Context ctx, boolean enabled) {
        try {
            int uid = ctx.getPackageManager().getPackageUid(XMSF_PACKAGE, 0);
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Class<?> helper = Class.forName("rikka.shizuku.SystemServiceHelper");
            IBinder connectivity = (IBinder) helper.getMethod("getSystemService", String.class)
                    .invoke(null, "connectivity");
            if (connectivity == null) return false;

            Class<?> wrapper = Class.forName("rikka.shizuku.ShizukuBinderWrapper");
            Object wrapped = wrapper.getConstructor(IBinder.class).newInstance(connectivity);

            Class<?> stub = Class.forName("android.net.IConnectivityManager$Stub");
            Object iConnectivity = stub.getMethod("asInterface", IBinder.class)
                    .invoke(null, wrapped);
            IslandLog.d("toggleXmsf uid=" + uid + " enabled=" + enabled);

            Method setChain = iConnectivity.getClass().getMethod("setFirewallChainEnabled",
                    int.class, boolean.class);
            setChain.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, true);

            Method setRule = iConnectivity.getClass().getMethod("setUidFirewallRule",
                    int.class, int.class, int.class);
            // 规则值：0=ALLOW，2=DENY
            setRule.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, uid, enabled ? 0 : 2);
            return true;
        } catch (Throwable t) {
            IslandLog.e("toggleXmsf failed: " + t);
            return false;
        }
    }
}
