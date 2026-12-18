package io.github.daqinshihuang.sesame.model.task.sesameSports;

import android.app.Activity;
import android.os.Looper;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;

import io.github.daqinshihuang.sesame.util.Log;

/**
 * 让「真 Nebula 容器」打开的目标页对用户隐形。
 *
 * <p>背景: 2026-12-13 真机对照证明 —— 服务端认的是支付宝 Nebula 容器在 native 层上报的
 * 「页面已打开」事件。模块自己 new 的不可见 WebView 绕开了容器, 页面渲染得再完整也不计数
 * (8 个版本、20+ 任务、服务端计数 0)。用 startActivity 走真容器是能计数的, 代价是界面被拉到前台。
 *
 * <p>所以这里不换容器, 只改容器窗口的显示属性: 尺寸保持全屏, 让 WebView 的布局、viewport、
 * IntersectionObserver 全按正常手机屏幕算; alpha=0 让用户看不见, FLAG_NOT_TOUCHABLE 让触摸
 * 穿透到底下的窗口, FLAG_NOT_FOCUSABLE 让它不抢输入焦点。页面在里面照常跑, 用户照常干别的。
 *
 * <p>2026-12-13 实测容器类名: com.alipay.mobile.nebulax.xriver.activity.XRiverActivity
 *
 * <p>为避免误伤用户自己划出来的 H5, 只在「模块刚发起打开」的短时间窗口内生效, 且必须命中容器类名。
 */
public final class SesameSportsWindow {

    private static final String TAG = "SPORTS";

    /** 触发隐形的有效时间窗: 覆盖模块发起打开到容器 resume 的整段(含首次冷启动)。 */
    private static final long ARM_WINDOW_MS = 60000L;

    private static volatile long armUntil = 0L;
    /** 模块的体育乐游记流程是否正在跑: 在跑期间出现的 H5 容器一律隐形, 不依赖单次 arm。 */
    private static volatile boolean running = false;
    private static volatile boolean reportedSkip = false;
    private static WeakReference<Activity> lastHidden = new WeakReference<>(null);

    private SesameSportsWindow() {
    }

    /** 流程开始/结束时调用。结束会清掉一切待命状态, 之后用户自己开的页面不受影响。 */
    public static void setRunning(boolean value) {
        running = value;
        if (!value) {
            armUntil = 0L;
            lastHidden = new WeakReference<>(null);
        }
        Log.record("体育乐游记🫥 隐形容器" + (value ? "开启" : "关闭"));
    }

    /** openUrl 发起前调用: 声明「接下来打开的容器请隐形」。 */
    public static void arm() {
        armUntil = System.currentTimeMillis() + ARM_WINDOW_MS;
        reportedSkip = false;
        Log.record("体育乐游记🫥 待命: 下一个 H5 容器将隐形");
    }

    /** 收尾: 取消待命, 防止窗口过期后误伤。 */
    public static void disarm() {
        armUntil = 0L;
    }

    /**
     * 容器 resume 之前调用: 命中就立刻改窗口, 赶在真正显示出来之前。
     * 由 {@code Instrumentation.callActivityOnResume} 触发 —— 任何 Activity 都必经这里,
     * 不像 {@code Activity.onResume} 会被子类重写而漏掉。
     */
    public static void applyIfArmed(Activity activity) {
        if (activity == null) {
            return;
        }
        long until = armUntil;
        boolean armed = until > 0L && System.currentTimeMillis() <= until;
        // 两个入口都算「该隐形」: 单次 arm, 或整个体育乐游记流程正在跑
        if (!armed && !running) {
            return;
        }
        if (!isH5Container(activity)) {
            if (armed && !reportedSkip) {
                reportedSkip = true;
                Log.record("体育乐游记🫥 待命中但未命中容器: " + activity.getClass().getName());
            }
            return;
        }
        armUntil = 0L;
        lastHidden = new WeakReference<>(activity);
        Log.record("体育乐游记🫥 命中容器, 开始隐形: " + activity.getClass().getName());
        hide(activity);
    }

    /** resume 之后补一次: 容器自己可能在 onCreate/onResume 里重设过窗口属性。 */
    public static void reinforce(Activity activity) {
        if (activity == null) {
            return;
        }
        Activity target = lastHidden.get();
        if (target == null || target != activity) {
            return;
        }
        hide(activity);
    }

    /** 在 resume 之后再补一次, 覆盖容器在 onResume 里重新设置窗口的情况。 */
    public static void reinforceDelayed(final Activity activity) {
        if (activity == null) {
            return;
        }
        // 没有待隐形的容器时直接返回: 这是每个 Activity resume 都会走的热路径，
        // 不该为一次永远不会生效的补丁新建 Handler 并 post 400ms 延迟任务
        Activity hidden = lastHidden.get();
        if (hidden == null || hidden != activity) {
            return;
        }
        Runnable task = () -> {
            Activity target = lastHidden.get();
            if (target != null && target == activity) {
                hide(activity);
            }
        };
        if (activity.getMainLooper() != null) {
            new android.os.Handler(activity.getMainLooper()).postDelayed(task, 400L);
        }
    }

    private static boolean isH5Container(Activity activity) {
        String name = activity.getClass().getName();
        return name.contains("H5Activity")
                || name.contains("H5PageActivity")
                || name.contains("XRiverActivity")
                || name.contains("Nebula")
                || name.contains("nebulacore")
                || name.contains("nebulax")
                // 2026-12-13 实测: 打开任务页前会先起一个 SchemeLauncherActivity 中转,
                // 它不隐形就会短暂闪前台(再跳 XRiverActivity), 是「闪一下」的直接来源。
                || name.contains("SchemeLauncherActivity");
    }

    private static void hide(final Activity activity) {
        // 时机很关键: onResume 之前 Window 还没 attach 到 WindowManager, 那时 setAttributes
        // 会被随后的 addView 覆盖掉, alpha 不生效。所以立刻改一次, 再在 attach 之后连补几次。
        //
        // 2026-12-13 14:xx 实测: 把窗口 x 挪到 -4000 反而整块变黑而且返回键无响应,
        // 所以不用"移出屏幕", 只靠 alpha=0 + 不接收触摸。这套参数是用户实测过"不闪"的组合。
        hideOnce(activity);
        postHide(activity, 80L);
        postHide(activity, 260L);
        postHide(activity, 700L);
        postHide(activity, 1500L);
        // 兜底: 45 秒后这个容器还活着就主动关掉, 防止卡在黑屏里退不出去
        scheduleSafetyFinish(activity, 45000L);
    }

    /** 卡死保护: 超时还在前台就自己关掉, 保证用户一定能退回上一层。 */
    private static void scheduleSafetyFinish(final Activity activity, long delayMs) {
        if (activity.getMainLooper() == null) {
            return;
        }
        new android.os.Handler(activity.getMainLooper()).postDelayed(() -> {
            try {
                if (!activity.isFinishing() && !activity.isDestroyed() && activity.hasWindowFocus()) {
                    Log.record("体育乐游记🫥 容器超时未退, 兜底关闭: "
                            + activity.getClass().getSimpleName());
                    activity.finish();
                }
            } catch (Throwable ignored) {
                // 已销毁就什么都不用做
            }
        }, delayMs);
    }

    private static void postHide(final Activity activity, long delayMs) {
        Runnable task = () -> hideOnce(activity);
        if (activity.getMainLooper() == null) {
            return;
        }
        new android.os.Handler(activity.getMainLooper()).postDelayed(task, delayMs);
    }

    private static void hideOnce(final Activity activity) {
        Runnable task = () -> {
            try {
                Window window = activity.getWindow();
                if (window == null) {
                    return;
                }
                WindowManager.LayoutParams lp = window.getAttributes();
                // 尺寸保持全屏: 页面按正常手机屏幕布局, 曝光判定才不会失败
                lp.width = WindowManager.LayoutParams.MATCH_PARENT;
                lp.height = WindowManager.LayoutParams.MATCH_PARENT;
                // 完全透明 + 不挡触摸 + 不抢焦点。不用 x 偏移, 偏移会让部分 ROM 整块填充黑色。
                lp.x = 0;
                lp.y = 0;
                lp.alpha = 0f;
                lp.dimAmount = 0f;
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                window.setAttributes(lp);
                android.view.View decor = window.getDecorView();
                if (decor != null) {
                    decor.setAlpha(0f);
                }
                Log.record("体育乐游记🫥 容器已移出屏幕: " + activity.getClass().getSimpleName());
            } catch (Throwable t) {
                Log.err(TAG, "容器移出屏幕失败", t);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            activity.runOnUiThread(task);
        }
    }
}
