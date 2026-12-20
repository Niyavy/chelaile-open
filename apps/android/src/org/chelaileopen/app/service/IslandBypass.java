package org.chelaileopen.app.service;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 可选的增强通道：发超级岛通知前临时断掉 com.xiaomi.xmsf 的网络，
 * 与 Nexio 的 withShizukuBypass 等价。
 *
 * 两条通道：
 *  - Root 通道（优先）：su -c "cmd connectivity set-chain3-enabled true;
 *    cmd connectivity set-package-networking-enabled false/true com.xiaomi.xmsf"
 *    —— 不依赖任何 Shizuku 类，实测可用。
 *  - Shizuku 通道（可选）：反射官方 rikka.shizuku.* API。
 *    注意：部分修改版 Shizuku（如 13.7.0-thedjchi）把 rikka.shizuku.Shizuku 等公开类
 *    混淆掉了，此时 state() 返回 STATE_UNSUPPORTED，属于预期，自动降级到 Root。
 *
 * 注意：不要注册 rikka.shizuku.ShizukuProvider。本 APK 里没有 Shizuku 的类，
 * 注册它会让系统安装 provider 时抛 ClassNotFoundException，应用启动即闪退。
 */
public final class IslandBypass {
    private IslandBypass() {
    }

    public static void init(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
    }

    private static final String XMSF_PACKAGE = "com.xiaomi.xmsf";
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final int FIREWALL_CHAIN_OEM_DENY = 9;
    private static final int REQUEST_CODE = 1001;

    public static final int STATE_UNSUPPORTED = 0;   // 未装 Shizuku / API 不可用
    public static final int STATE_RUNNING = 1;       // 服务在跑但未授权
    public static final int STATE_AUTHORIZED = 2;    // 在跑且已授权

    private static Context appCtx;
    private static Boolean rootFlag;

    /** 本机是否装了 Shizuku（只看包名，不加载它的类） */
    public static boolean shizukuInstalled() {
        try {
            return appCtx != null && appCtx.getPackageManager()
                    .getPackageInfo(SHIZUKU_PACKAGE, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 保留旧名，等价于 shizukuInstalled() */
    public static boolean shizukuAvailable() {
        return shizukuInstalled();
    }

    private static boolean ensureBinder() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            long deadline = SystemClock.elapsedRealtime() + 300L;
            while (true) {
                Object pong = shizuku.getMethod("pingBinder").invoke(null);
                if (Boolean.TRUE.equals(pong)) return true;
                if (SystemClock.elapsedRealtime() >= deadline) return false;
                try {
                    Thread.sleep(25);
                } catch (InterruptedException ignored) {
                    return false;
                }
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shizuku 状态：用于设置页诊断与条件分支 */
    public static int state() {
        // 只对官方 API 类名反射。部分修改版 Shizuku 把 rikka.shizuku.Shizuku 等公开类
        // 混淆掉了，此时 ClassNotFoundException 是预期结果，不报错、直接当不可用。
        if (!shizukuInstalled()) return STATE_UNSUPPORTED;
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            if (!ensureBinder()) return STATE_UNSUPPORTED;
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

    /** 清掉探测缓存，下次重新检测（设置页「检测增强通道」按钮用） */
    public static void resetProbe() {
        rootFlag = null;
    }

    /** 是否有 Root（su 能拿到 uid=0 或 shell） */
    public static boolean rootAvailable() {
        if (rootFlag != null) return rootFlag;
        boolean ok = false;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            int rc = p.waitFor();
            String out = readStream(p.getInputStream());
            ok = rc == 0 && (out.contains("uid=0") || out.contains("uid=2000"));
            IslandLog.d("rootAvailable rc=" + rc + " out=" + out);
            // 有些 Root 管理器先弹授权/超时返回空输出；再探一次 su 是否可用
            if (!ok) {
                Process p2 = Runtime.getRuntime().exec(new String[]{"su", "-c", "true"});
                int rc2 = p2.waitFor();
                ok = rc2 == 0;
                IslandLog.d("rootAvailable2 rc=" + rc2);
            }
            // 兜底：换一种 su 调用形式再试
            if (!ok) {
                Process p3 = Runtime.getRuntime().exec(new String[]{"su", "0", "sh", "-c", "id"});
                int rc3 = p3.waitFor();
                String out3 = readStream(p3.getInputStream());
                ok = rc3 == 0 && (out3.contains("uid=0") || out3.contains("uid=2000"));
                IslandLog.d("rootAvailable3 rc=" + rc3 + " out=" + out3);
            }
        } catch (Throwable ignored) {
        }
        rootFlag = ok;
        IslandLog.d("rootAvailable=" + ok);
        return ok;
    }

    /** 能否真正执行 bypass：有 Root（优先）或 Shizuku 已授权 */
    public static boolean canBypass() {
        if (rootAvailable()) return true;
        return isAvailable();
    }

    private static String readStream(java.io.InputStream in) {
        try {
            byte[] buf = new byte[512];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n);
        } catch (Throwable t) {
            return "";
        }
    }

    private static final class PermissionListener {
        final Runnable onDone;
        Object proxy;

        PermissionListener(Runnable onDone) {
            this.onDone = onDone;
        }
    }

    private static PermissionListener pendingListener;

    /**
     * 请求 Shizuku 授权。用 java.lang.reflect.Proxy 动态实现 OnRequestPermissionResultListener，
     * 不依赖 Shizuku 的编译期类。仅在官方 API 类存在时有意义。
     */
    public static void requestPermission(android.app.Activity activity, Runnable onDone) {
        if (appCtx == null && activity != null) appCtx = activity.getApplicationContext();
        try {
            final Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            if (!ensureBinder()) return;
            Object perm = shizuku.getMethod("checkSelfPermission").invoke(null);
            if (perm instanceof Integer && ((Integer) perm) == PackageManager.PERMISSION_GRANTED) {
                if (onDone != null) onDone.run();
                return;
            }
            final Class<?> listenerCls = Class.forName("rikka.shizuku.Shizuku$OnRequestPermissionResultListener");
            final PermissionListener pl = new PermissionListener(onDone);
            pl.proxy = Proxy.newProxyInstance(
                    listenerCls.getClassLoader(), new Class<?>[]{listenerCls},
                    (proxy, method, args) -> {
                        if ("onRequestPermissionResult".equals(method.getName())) {
                            try {
                                shizuku.getMethod("removeRequestPermissionResultListener", listenerCls)
                                        .invoke(null, proxy);
                            } catch (Throwable ignored) {
                            }
                            if (pl.onDone != null) {
                                if (appCtx != null) {
                                    appCtx.getMainExecutor().execute(pl.onDone);
                                } else {
                                    pl.onDone.run();
                                }
                            }
                        }
                        return null;
                    });
            pendingListener = pl;
            shizuku.getMethod("addRequestPermissionResultListener", listenerCls)
                    .invoke(null, pl.proxy);
            shizuku.getMethod("requestPermission", int.class).invoke(null, REQUEST_CODE);
            IslandLog.d("requestPermission sent");
        } catch (Throwable t) {
            IslandLog.e("requestPermission failed: " + t);
        }
    }

    /**
     * 统一入口：有 Root → Root 通道；否则 Shizuku 已授权 → Shizuku 防火墙；都没有 → false。
     * enabled=false 表示断掉 XMSF 网络（发通知前），enabled=true 表示恢复。
     */
    public static boolean toggleXmsf(Context ctx, boolean enabled) {
        if (ctx != null && appCtx == null) appCtx = ctx.getApplicationContext();
        // Root 优先：不依赖 Shizuku 的类是否被混淆，实测 cmd connectivity 通道可用
        if (rootAvailable()) {
            boolean ok = toggleXmsfViaRoot(ctx, enabled);
            if (ok) return true;
            IslandLog.d("root toggle failed, try shizuku");
        }
        if (state() == STATE_AUTHORIZED) {
            boolean ok = toggleXmsfViaFirewall(ctx, enabled);
            IslandLog.d("toggleXmsf(shizuku) enabled=" + enabled + " ok=" + ok);
            if (ok) return ok;
        }
        IslandLog.d("toggleXmsf no privilege enabled=" + enabled);
        return false;
    }

    /**
     * 用 Shizuku 以 shell 身份改 XMSF 的防火墙规则：
     * connectivity binder → IConnectivityManager.Stub.asInterface →
     * setFirewallChainEnabled(9, true) → setUidFirewallRule(9, uid, enabled?ALLOW(0):DENY(2))。
     */
    public static boolean toggleXmsfViaFirewall(Context ctx, boolean enabled) {
        if (ctx != null && appCtx == null) appCtx = ctx.getApplicationContext();
        try {
            int uid = ctx.getPackageManager().getPackageUid(XMSF_PACKAGE, 0);
            Class<?> helper = Class.forName("rikka.shizuku.SystemServiceHelper");
            IBinder connectivity = (IBinder) helper.getMethod("getSystemService", String.class)
                    .invoke(null, "connectivity");
            if (connectivity == null) return false;

            Class<?> wrapper = Class.forName("rikka.shizuku.ShizukuBinderWrapper");
            Object wrapped = wrapper.getConstructor(IBinder.class).newInstance(connectivity);

            Class<?> stub = Class.forName("android.net.IConnectivityManager$Stub");
            Object iConnectivity = stub.getMethod("asInterface", IBinder.class)
                    .invoke(null, wrapped);

            Method setChain = iConnectivity.getClass().getMethod("setFirewallChainEnabled",
                    int.class, boolean.class);
            setChain.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, true);

            Method setRule = iConnectivity.getClass().getMethod("setUidFirewallRule",
                    int.class, int.class, int.class);
            // 规则值：0=ALLOW，2=DENY
            setRule.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, uid, enabled ? 0 : 2);
            IslandLog.d("toggleXmsfFirewall uid=" + uid + " enabled=" + enabled);
            return true;
        } catch (Throwable t) {
            IslandLog.e("toggleXmsfFirewall failed: " + t);
            return false;
        }
    }

    /**
     * Root 通道：直接用 cmd connectivity 的 FIREWALL_CHAIN_OEM_DENY_3 链
     * （set-chain3-enabled / set-package-networking-enabled）开关 XMSF 的网络。
     */
    public static boolean toggleXmsfViaRoot(Context ctx, boolean enabled) {
        try {
            // chain3 = FIREWALL_CHAIN_OEM_DENY_3，等价于 Nexio 用的链 9；
            // set-package-networking-enabled false 即断掉 XMSF 网络，true 恢复。
            String proc = "cmd connectivity set-chain3-enabled true; "
                    + "cmd connectivity set-package-networking-enabled "
                    + (enabled ? "true " : "false ") + XMSF_PACKAGE
                    + "; echo rc=$?";
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", proc});
            int rc = p.waitFor();
            String out = readStream(p.getInputStream());
            IslandLog.d("root toggle enabled=" + enabled + " rc=" + rc + " out=" + out);
            return rc == 0;
        } catch (Throwable t) {
            IslandLog.e("root toggle failed: " + t);
            return false;
        }
    }
}
