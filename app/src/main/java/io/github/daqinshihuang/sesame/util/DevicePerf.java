package io.github.daqinshihuang.sesame.util;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

/**
 * 低端/低版本设备判定：把「纯观感」和「非关键后台工作」降级，换取宿主与界面的流畅度。
 * <p>结果在进程内不会变，只判断一次并缓存，避免每次生命周期回调/每一帧都去查系统服务。
 */
public final class DevicePerf {
    /** 总内存低于 3 GB 视为低端机（与系统 isLowRamDevice 一起判断） */
    private static final long LOW_RAM_BYTES = 3L * 1024 * 1024 * 1024;
    private static volatile Boolean lowEnd;

    private DevicePerf() {
    }

    /**
     * 是否属于低端/低版本设备：Android 9 及以下，或系统标记的低内存设备，或总内存不足 3 GB。
     * <p>context 为空时只按系统版本判断；查不到内存信息按「非低端」处理，避免误伤。
     */
    public static boolean isLowEnd(Context context) {
        Boolean cached = lowEnd;
        if (cached != null) {
            return cached;
        }
        boolean low = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P;
        if (!low && context != null) {
            try {
                ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (manager != null) {
                    low = manager.isLowRamDevice();
                    if (!low) {
                        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                        manager.getMemoryInfo(info);
                        low = info.totalMem > 0 && info.totalMem < LOW_RAM_BYTES;
                    }
                }
            } catch (Throwable ignored) {
                // 系统服务不可用时按非低端处理
            }
        }
        lowEnd = low;
        return low;
    }

    /** 非关键 Hook 的安装延迟：低端机拉长，普通机也给冷启动让路 */
    public static long deferredHookDelayMs(Context context) {
        return isLowEnd(context) ? 8_000L : 3_000L;
    }
}
