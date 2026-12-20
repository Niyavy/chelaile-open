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
final class IslandBypass {
    private IslandBypass() {
    }

    private static final String XMSF_PACKAGE = "com.xiaomi.xmsf";
    private static final int FIREWALL_CHAIN_OEM_DENY = 9;

    /** Shizuku 存在、binder 存活且已授权 */
    static boolean isAvailable() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object pong = shizuku.getMethod("pingBinder").invoke(null);
            if (!Boolean.TRUE.equals(pong)) return false;
            Object perm = shizuku.getMethod("checkSelfPermission").invoke(null);
            return perm instanceof Integer && ((Integer) perm) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 用 Shizuku 以 shell 身份改 XMSF 的防火墙规则：
     * 获取 connectivity binder → asInterface → setFirewallChainEnabled(9, true) →
     * setUidFirewallRule(9, uid, enabled ? ALLOW(0) : DENY(2))。
     */
    static boolean toggleXmsf(Context ctx, boolean enabled) {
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

            Method setChain = iConnectivity.getClass().getMethod("setFirewallChainEnabled",
                    int.class, boolean.class);
            setChain.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, true);

            Method setRule = iConnectivity.getClass().getMethod("setUidFirewallRule",
                    int.class, int.class, int.class);
            setRule.invoke(iConnectivity, FIREWALL_CHAIN_OEM_DENY, uid, enabled ? 0 : 2);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
