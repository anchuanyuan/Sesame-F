package io.github.daqinshihuang.sesame.hook;

import static io.github.daqinshihuang.sesame.hook.SimplePageManager.addHandler;
import static io.github.daqinshihuang.sesame.hook.SimplePageManager.enableWindowMonitoring;
import io.github.daqinshihuang.sesame.hook.CaptchaHook;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Application;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;

import dalvik.system.BaseDexClassLoader;

import io.github.daqinshihuang.sesame.util.compat.XC_MethodHook;
import io.github.daqinshihuang.sesame.util.compat.XposedBridge;

import io.github.daqinshihuang.sesame.util.XHelpers;
import io.github.daqinshihuang.sesame.dingtalk.DdHostEntry;
import io.github.daqinshihuang.sesame.util.compat.XC_LoadPackage;

import java.lang.ref.WeakReference;
import java.util.Objects;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.daqinshihuang.sesame.util.compat.XC_MethodReplacement;
import io.github.daqinshihuang.sesame.BuildConfig;
import io.github.daqinshihuang.sesame.data.AccountSwitchConfig;
import io.github.daqinshihuang.sesame.data.ConfigV2;
import io.github.daqinshihuang.sesame.data.Model;
import io.github.daqinshihuang.sesame.data.ModelGroup;
import io.github.daqinshihuang.sesame.data.RunType;
import io.github.daqinshihuang.sesame.data.TokenConfig;
import io.github.daqinshihuang.sesame.data.ViewAppInfo;
import io.github.daqinshihuang.sesame.data.task.BaseTask;
import io.github.daqinshihuang.sesame.data.task.ModelTask;
import io.github.daqinshihuang.sesame.entity.AlipayVersion;
import io.github.daqinshihuang.sesame.entity.FriendWatch;
import io.github.daqinshihuang.sesame.entity.RpcEntity;
import io.github.daqinshihuang.sesame.model.base.TaskCommon;
import io.github.daqinshihuang.sesame.model.extensions.TestRpc;
import io.github.daqinshihuang.sesame.model.normal.base.BaseModel;
import io.github.daqinshihuang.sesame.model.task.antMember.AntMemberRpcCall;
import io.github.daqinshihuang.sesame.model.task.friend.FriendAddRunner;
import io.github.daqinshihuang.sesame.model.task.friend.FriendCleanupModel;
import io.github.daqinshihuang.sesame.model.task.manual.ManualTaskRunner;
import io.github.daqinshihuang.sesame.model.task.protectEcology.ProtectEcology;
import io.github.daqinshihuang.sesame.rpc.bridge.NewRpcBridge;
import io.github.daqinshihuang.sesame.rpc.bridge.OldRpcBridge;
import io.github.daqinshihuang.sesame.data.AppConfig;
import io.github.daqinshihuang.sesame.rpc.bridge.RpcBridge;
import io.github.daqinshihuang.sesame.rpc.bridge.RpcVersion;
import io.github.daqinshihuang.sesame.rpc.intervallimit.RpcIntervalLimit;
import io.github.daqinshihuang.sesame.util.ClassUtil;
import io.github.daqinshihuang.sesame.util.DevicePerf;
import io.github.daqinshihuang.sesame.util.FileUtil;
import io.github.daqinshihuang.sesame.util.FeatureFlagStore;
import io.github.daqinshihuang.sesame.util.KeepAliveHelper;
import io.github.daqinshihuang.sesame.util.Log;
import io.github.daqinshihuang.sesame.util.NetworkUtil;
import io.github.daqinshihuang.sesame.util.NotificationUtil;
import io.github.daqinshihuang.sesame.util.PermissionUtil;
import io.github.daqinshihuang.sesame.util.Statistics;
import io.github.daqinshihuang.sesame.util.Status;
import io.github.daqinshihuang.sesame.util.StringUtil;
import io.github.daqinshihuang.sesame.util.TimeUtil;
import io.github.daqinshihuang.sesame.util.idMap.UserIdMap;
import io.github.daqinshihuang.sesame.model.task.antForest.AntForestEnergyLog;
import io.github.daqinshihuang.sesame.model.task.antForest.FriendCleanup;
import lombok.Getter;

public class ApplicationHook {

    private static final String TAG = ApplicationHook.class.getSimpleName();

    /** 旧版滑动手势支持的最高支付宝版本，超过则走拼图/RDS 验证链路 */
    private static final String LEGACY_SLIDER_MAX_VERSION = "10.6.58.99999";

    /** 好友个人主页所属的小程序 appId（抓包取证）。 */
    private static final String PROFILE_APP_ID = "20002167";
    /** 承载小程序页的容器 Activity 全类名。 */
    private static final String PROFILE_CONTAINER_CLASS = "com.alipay.android.phone.xriver.bundlex.CSGAPushActivity";
    /** 模块 App 点击好友行时写入的待打开标记，与 Kotlin 侧 PENDING_PROFILE_FILE 保持一致。 */
    private static final String PENDING_PROFILE_FILE = "pending_profile.txt";
    /** 待打开标记的有效期：超过这个时间视为用户早已放弃，冷启动后再跳转会很突兀。 */
    private static final long PENDING_PROFILE_TTL = 20_000L;
    /** 上次打开的好友主页，用于屏蔽模块 App 补发的重复广播。 */
    private static String lastProfileUserId;
    private static long lastProfileTime;
    /** 上一次打开的好友页容器（CSGAPushActivity）；再打开新好友时先关掉它，返回才会回到主界面而不是上一个好友。 */
    private static WeakReference<Activity> lastProfileActivity = new WeakReference<>(null);
    /** 好友跳转发起时间：紧随其后创建的小程序容器页即视为好友页。 */
    private static long profileOpenExpectAt;
    /** 跳转发起后多久内创建的容器页仍算好友页，需覆盖冷启动耗时。 */
    private static final long PROFILE_CONTAINER_EXPECT_WINDOW = 10_000L;
    /** 待打开标记的文件检查节流：onResume 与 onWindowFocusChanged 两个全局 Hook 都会触发，按间隔去重，避免每个 Activity 生命周期都 stat 一次磁盘。 */
    private static volatile long pendingProfileLastCheckAt = 0L;
    private static final long PENDING_PROFILE_CHECK_INTERVAL_MS = 500L;

    @Getter
    private static final String modelVersion = BuildConfig.VERSION_NAME;

    /** 实际加载本模块的框架信息，由 libxposed 入口读取并随宿主状态回包传给首页。 */
    private static volatile String runtimeFrameworkName;
    private static volatile boolean runtimeFrameworkRootKnown;
    private static volatile boolean runtimeFrameworkRoot;
    private static volatile String runtimeModuleApkPath;

    private static final Map<Object, Object[]> rpcHookMap = new ConcurrentHashMap<>();

    private static final Map<String, PendingIntent> wakenAtTimeAlarmMap = new ConcurrentHashMap<>();

    @Getter
    private static volatile ClassLoader classLoader = null;

    @Getter
    private static volatile Object microApplicationContextObject = null;

    /** 宿主服务实例缓存：findServiceByInterface 是高频反射，而服务实例在进程内稳定，缓存避免每次 onResume 等生命周期回调重复反射查找。 */
    private static final Map<String, Object> serviceObjectCache = new ConcurrentHashMap<>();

    // 新增：全局静态变量，存储当前进程名
    public static volatile String processName; // 供其他方法（如 startIfNeeded）调用
    /** 本地 HTTP 实际监听端口（0=未启动）：8080 被占用时会换备用端口，配对回包要把它带给模块 App */
    public static volatile int httpPort;

    /** 模块 App 自己的包名：须与 app/build.gradle 的 applicationId 一致，用于校验广播发送方 */
    private static final String MODULE_PACKAGE_NAME = "io.github.daqinshihuang.sesame";
    /** 宿主包名：配对回包与状态回包必须定向到它，否则第三方也能收到 */
    private static final String HOST_PACKAGE_NAME = "com.eg.android.AlipayGphone";
    /** adb shell 的 uid：`adb shell am broadcast` 以它发送，放行以便命令行调试 */
    private static final int SHELL_UID = 2000;

    /** App → 宿主：请求配对。无校验（回包定向且幂等），第三方触发也拿不到令牌 */
    public static final String ACTION_PAIR_REQUEST = HOST_PACKAGE_NAME + ".sesame_f.pair.request";
    /** 宿主 → App：配对回包，带令牌与 challenge，必须 setPackage 定向 */
    public static final String ACTION_PAIR_RESULT = MODULE_PACKAGE_NAME + ".pair.result";
    /** 系统代发：定时唤醒。靠 alarm_nonce 校验，不依赖发送方 uid */
    public static final String ACTION_ALARM_EXECUTE = HOST_PACKAGE_NAME + ".sesame_f.alarm.execute";
    /** App → 宿主：带令牌的受控通道（restart/reloadConfig/execute/status/openProfile） */
    public static final String ACTION_CONTROL = HOST_PACKAGE_NAME + ".sesame_f.control";
    /** 宿主 → App：control 的 status 回包，必须 setPackage 定向 */
    public static final String ACTION_STATUS_REPLY = MODULE_PACKAGE_NAME + ".status";
    /** 宿主 → App：账号列表同步结果回包，必须 setPackage 定向 */
    public static final String ACTION_ACCOUNT_SYNC_REPLY = MODULE_PACKAGE_NAME + ".accountsync";

    /**
     * control 通道接受的 op。{@code rpctest} 绝不入内：那是「任意 method + data 打进 RPC 层」，
     * 只在调试场景走 HTTP；森林查询、走路路径改走 {@code forestQuery}/{@code walkPath}，
     * method 由宿主侧按枚举校验，等价于固定动作。
     */
    private static final java.util.Set<String> CONTROL_OPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "restart", "reloadConfig", "execute", "manualTask", "status", "openProfile", "forestQuery", "walkPath",
            "syncAccounts", "refreshNotice", "switchExecute", "refreshCooperateList", "deleteFriend", "pushConfig"));
    /** 森林查询允许的 method，与扩展页按钮一一对应 */
    private static final java.util.Set<String> FOREST_QUERY_METHODS = new java.util.HashSet<>(java.util.Arrays.asList(
            "getWateredItems", "getWateringItems", "getTreeItems", "getNewTreeItems",
            "queryAreaTrees", "getUnlockTreeItems", "fillWateredFriendList"));
    /** 自定义走路路径允许的 method */
    private static final java.util.Set<String> WALK_PATH_METHODS = new java.util.HashSet<>(java.util.Arrays.asList(
            "addCustomWalkPathId", "addCustomWalkPathIdQueue", "clearCustomWalkPathIdQueue"));
    /**
     * control 通道频控：按 op 分维度计时。共用一张表时探活（3s 一次）会永远撞窗口，
     * 并让紧接着的 restart/execute 被判为「过于频繁」。
     */
    private static final long CONTROL_MIN_INTERVAL_STATUS = 2_000L;
    private static final long CONTROL_MIN_INTERVAL_RESTART = 10_000L;
    private static final long CONTROL_MIN_INTERVAL_EXECUTE = 60_000L;
    /** 跳转兜底是 App 侧 1.5s 后补发，窗口必须比它短，否则连点不同好友时兜底会被吞掉 */
    private static final long CONTROL_MIN_INTERVAL_OPEN_PROFILE = 1_000L;
    /** 手动刷新账号列表：允许连续点，窗口只挡住狂刷 */
    private static final long CONTROL_MIN_INTERVAL_SYNC_ACCOUNTS = 3_000L;
    /**
     * 跨账号执行：切号 + 跑模块 + 切回来要十几秒，窗口只用来挡住连点。
     * <p>真正的互斥在 {@link AccountSwitchController} 里（在途时直接拒绝新请求）。
     */
    private static final long CONTROL_MIN_INTERVAL_SWITCH_EXECUTE = 10_000L;
    /**
     * 刷新状态栏：窗口要比 restart 短。
     * <p>改定时执行时间点时用户可能连着改好几次，每次都要能刷到，
     * 落在 restart 的 10 秒窗口里就会被吞掉。
     */
    private static final long CONTROL_MIN_INTERVAL_REFRESH_NOTICE = 1_000L;
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicLong> lastControlAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 令牌未恢复前，探活可能持续失败；总记录每分钟只留一条，详细排障仍看抓包日志。 */
    private static final long CONTROL_TOKEN_FAILURE_LOG_INTERVAL = 60_000L;
    private static final java.util.concurrent.atomic.AtomicLong lastControlTokenFailureLogAt =
            new java.util.concurrent.atomic.AtomicLong(0);
    /** 配对请求的频控：第三方刷这条 action 只会让我们多发定向广播 */
    private static final long PAIR_MIN_INTERVAL = 60_000L;
    private static final java.util.concurrent.atomic.AtomicLong lastPairAt =
            new java.util.concurrent.atomic.AtomicLong(0);
    /** 本进程使用的 HTTP 鉴权令牌：配对口令与闹钟 nonce 都由它派生 */
    private static volatile String httpToken;
    /** 当前 hook 实例：initHandler 一族是实例方法，受控通道需要从静态入口回调它们 */
    private static volatile ApplicationHook self;

    @Getter
    private static volatile Context context = null; // 全局上下文，对应 Kotlin 的 appContext
    @SuppressLint("StaticFieldLeak")
    private static volatile Service service; // 目标 Service 实例，也是 Context 子类

    @Getter
    private static volatile AlipayVersion alipayVersion = new AlipayVersion("");

    @Getter
    private static volatile boolean hooked = false;

    private static volatile boolean init = false;

    /** 标记一次重载是否正在进行，避免重载期间被主线程反复丢后台线程造成重复初始化 */
    private static volatile boolean initializing = false;

    private static volatile Calendar dayCalendar;

    @Getter
    private static volatile boolean offline = false;

    @Getter
    private static final AtomicInteger reLoginCount = new AtomicInteger(0);

    @Getter
    private static Handler mainHandler;

    private static BaseTask mainTask;

    /** 自动切号调度器与宿主交互入口 */
    private final AccountSwitchController.Host accountSwitchHost =
            new AccountSwitchController.Host() {
                @Override
                public String currentUid() {
                    // 统一用账号服务：与 initialize/resume 的判定口径一致，
                    // 否则同一个账号会被两套数据源判成不同而反复重载
                    return resolveLoggedUid();
                }

                @Override
                public boolean isReadyForSwitch() {
                    return init && !offline && service != null && resolveLoggedUid() != null;
                }

                @Override
                public boolean initialize(String uid, boolean startMain) {
                    // 判定用支付宝账号服务（AuthService）而不是社交服务（getUserId）：
                    // 切号刚生效时社交服务可能还没刷新，两者不一致会被误判成「切号失败」，
                    // 于是走了 resume() 分支用旧账号的配置继续跑新账号。
                    String current = resolveLoggedUid();
                    if (!StringUtil.isEmpty(uid) && !uid.equals(current)) {
                        // 实际登录账号还没切过来时不能初始化，否则会把上一个账号的配置加载进内存
                        Log.record("自动切号🔄️ 已登录账号与目标不一致，跳过配置加载: 目标["
                                + uid + "] 实际[" + current + "]");
                        return false;
                    }
                    Boolean result = initHandler(true, startMain);
                    return Boolean.TRUE.equals(result);
                }

                @Override
                public void pause() {
                    try {
                        if (mainTask != null) {
                            mainTask.stopTask();
                        }
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#暂停主任务失败", t);
                    }
                    ModelTask.stopAllTask();
                    // 任务停止后把当前账号的内存配置落盘，保证切完号后 UI 从磁盘读到的是最新配置
                    try {
                        ConfigV2.save(UserIdMap.getCurrentUid(), false);
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#切号前保存配置失败", t);
                    }
                }

                @Override
                public void resume() {
                    offline = false;
                    String uid = resolveLoggedUid();
                    // 失败恢复：登录账号与内存配置不一致（切号已生效但初始化失败/登录态抖动）时，
                    // 按实际登录的账号重新加载配置，避免用上一个账号的配置继续跑任务
                    if (!StringUtil.isEmpty(uid) && !uid.equals(UserIdMap.getCurrentUid())) {
                        Log.record("自动切号🔄️ 恢复运行：登录账号与内存配置不一致，重新加载配置");
                        if (Boolean.TRUE.equals(initHandler(true, true))) {
                            return;
                        }
                    }
                    AccountSwitchController.onRunResumed(uid);
                    // pause() 刚停掉主任务时，它的执行槽可能还没被上一代线程归还：
                    // 此时 startTask 会因抢不到槽而放弃，本轮就白跑（下次要等一整个执行间隔）。
                    // startMainTask 内部会重试，等上一代线程退出后再起跑。
                    startMainTask();
                }
            };

    /**
     * 当前支付宝真实登录账号：优先用账号服务（AuthService），取不到再退回社交服务。
     * <p>切号判定必须用这一个数据源：社交服务 {@code getUserId()} 在切号后可能滞后，
     * 两个数据源混用会把「切号已生效」误判成「切号失败」。
     */
    private static String resolveLoggedUid() {
        String uid = AlipayAccountSwitchBridge.currentUid();
        return StringUtil.isEmpty(uid) ? getUserId() : uid;
    }

    private static RpcBridge rpcBridge;

    @Getter
    private static RpcVersion rpcVersion;

    private static PowerManager.WakeLock wakeLock;

    /**
     * WiFi 锁：防止系统在息屏/深睡时关掉 WiFi 射频。
     * <p>与 {@link #wakeLock} 分工不同：{@code PARTIAL_WAKE_LOCK} 只保证 CPU 不睡，
     * 而闹钟唤醒时 WiFi 射频可能仍在休眠（系统 WiFi 省电策略），
     * 此时进程立刻发 RPC 会打在 WiFi 重连的空档上，宿主弹「连接失败，请确认网络设置」。
     * 持有 WiFi 锁可让射频保持连接，等网络真正就绪再发请求。
     */
    private static android.net.wifi.WifiManager.WifiLock wifiLock;

    /** WiFi 锁申请失败时只提示一次，避免每次重载都刷一行 */
    private static volatile boolean wifiLockWarned = false;

    private static PendingIntent alarm0Pi;

    private static XC_MethodHook.Unhook rpcRequestUnhook;

    private static XC_MethodHook.Unhook rpcResponseUnhook;

    // ---- MTOP dump hook: 捕获宿主 mtopsdk 实例供 MtopSender 复用(芝麻狗/体育乐游记等主动发 MTOP) ----
    /** MTOP 抓包 hook 安装标记 */
    private static volatile boolean mtopDumpHooksInstalled = false;

    /** MTOP 抓包重试次数(mtopsdk 启动早期可能尚未加载) */
    private static final AtomicInteger mtopRetryCount = new AtomicInteger(0);

    /** MTOP dump 去重窗口: 同一 builder 在窗口内只打印一次, 防止 build 兜底与 sync/async 双通道重复刷屏 */
    private static final Map<Object, Long> mtopDumpRecent =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, Long>());

    private static final long MTOP_DUMP_DEDUP_MS = 1000L;

    /** ClassLoader 加载钩安装标记: 监听到 mtopsdk 类加载时立即补装捕获 hook */
    private static volatile boolean mtopLoaderHookInstalled = false;

    /** MtopBuilder 是否已能由宿主 ClassLoader 主动加载（成功则不挂 loadClass 热路径 hook） */
    private static volatile boolean mtopBuilderLocated = false;

    /** 防止 installMtopDumpHooks 在 loadClass 钩回调里递归重入 */
    private static final ThreadLocal<Boolean> mtopHookGuard = new ThreadLocal<>();

    private static BroadcastReceiver broadcastReceiver = null;

    private static volatile boolean broadcastReceiverRegistered = false;

    /** 主进程"模块初始化开始"标记是否已打印（供日志查看器按轮分组，每个主进程加载周期只打一次） */
    private static volatile boolean initStartLogged = false;

    /** Application.attach 与目标 Service 共用宿主初始化，任意一路先到达都只执行一次。 */
    private static final AtomicBoolean hostContextInitialized = new AtomicBoolean();

    public static void setOffline(boolean offline) {
        ApplicationHook.offline = offline;
    }

    static void setRuntimeFrameworkInfo(String name, boolean rootKnown, boolean root, String moduleApkPath) {
        runtimeFrameworkName = name;
        runtimeFrameworkRootKnown = rootKnown;
        runtimeFrameworkRoot = root;
        runtimeModuleApkPath = moduleApkPath;
    }

    /** 现代框架完成模块加载后的公共初始化；框架相关日志由 LibXposedEntry 记录。 */
    static void onModernModuleLoaded() {
        try {
            // 加载起点标记：置于 AppConfig.load 之前，供日志查看器把整个加载阶段归到其后一轮的开头。
            // 仅主进程打印，与 handleLoadPackage 的兜底打印共用去重标志
            if (ClassUtil.PACKAGE_NAME.equals(getCurrentProcessName(ClassUtil.PACKAGE_NAME)) && !initStartLogged) {
                initStartLogged = true;
                Log.i("模块初始化开始");
            }
            // 读取与 App 共享的日志开关配置，使各分项开关在本进程真正生效
            AppConfig.load();
            // 模块已在 LSPosed 中启用：入口被调用即代表已启用，
            // 直接标记为已激活（与是否打开 / hook 支付宝无关）
            ViewAppInfo.setRunTypeByCode(RunType.MODEL.getCode());
            // 若 UI 已启动，发同进程广播实时刷新界面
            Application app = (Application) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            if (app != null) {
                sendStatusBroadcast(app);
            }
        } catch (Throwable t) {
            // 模块激活相关步骤（配置加载/激活标记/激活广播）失败必须可见，否则「模块没生效」毫无线索
            Log.printStackTrace(TAG + " onModernModuleLoaded", t);
        }
    }

    /** 当前进程名；取不到时回退包名（行为同旧版） */
    static String getCurrentProcessName(String fallback) {
        // 首选 /proc/self/cmdline：不依赖 ActivityThread 是否已完成 attach。
        // onModuleLoaded 等早期阶段 currentProcessName() 仍为空，会误回退包名，
        // 导致各子进程被当成主进程（重复初始化 / 加载标记刷屏）
        try {
            byte[] buf = new byte[256];
            int n;
            try (java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline")) {
                n = in.read(buf);
            }
            if (n > 0) {
                int end = 0;
                while (end < n && buf[end] != 0) {
                    end++;
                }
                if (end > 0) {
                    String name = new String(buf, 0, end, java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (!name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignored) {
            // 读取失败时落到 ActivityThread 反射
        }
        try {
            Object processName = Class.forName("android.app.ActivityThread")
                    .getMethod("currentProcessName").invoke(null);
            if (processName instanceof String && !((String) processName).isEmpty()) {
                return (String) processName;
            }
            Log.i(TAG, "getCurrentProcessName empty, fallback=" + fallback);
        } catch (Throwable t) {
            Log.i(TAG, "getCurrentProcessName failed, fallback=" + fallback);
        }
        return fallback;
    }

    /** 宿主进程未捕获异常记录器是否已安装（每个进程各装一次） */
    private static volatile boolean hostCrashRecorderInstalled;

    /**
     * 诊断用：把支付宝进程里未捕获的异常写进模块错误日志。
     * <p>模块自己的 UncaughtExceptionHandler 只装在模块进程，宿主闪退时拿不到任何堆栈；
     * 这里接管后先落盘再交还原处理器，保持宿主原本的退出行为不变。
     */
    private static void installHostCrashRecorder() {
        if (hostCrashRecorderInstalled) {
            return;
        }
        hostCrashRecorderInstalled = true;
        try {
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    Log.printStackTrace("宿主进程未捕获异常#线程="
                            + (thread == null ? "未知" : thread.getName())
                            + " 进程=" + processName, throwable);
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                }
            });
        } catch (Throwable t) {
            Log.err(TAG, "安装宿主崩溃记录器失败:", t);
        }
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        // 先提取进程名并赋值给全局变量
        processName = lpparam.processName; // 新增：将 Xposed 提供的进程名赋值给全局变量
        // 诊断：支付宝进程崩溃时模块自身捕获不到堆栈，这里接管未捕获异常写进错误日志
        installHostCrashRecorder();
        // 钉钉：仅主进程部署「贴贴浇水」，任何失败都不影响支付宝侧
        if (DdHostEntry.PACKAGE_NAME.equals(lpparam.packageName)
                && DdHostEntry.PACKAGE_NAME.equals(lpparam.processName)) {
            try {
                DdHostEntry.install(lpparam);
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
            }
            return;
        }
        if (ClassUtil.PACKAGE_NAME.equals(lpparam.packageName)
                && !ClassUtil.PACKAGE_NAME.equals(lpparam.processName)) {
            installSubProcessCapture(lpparam);
            return;
        }
        if (ClassUtil.PACKAGE_NAME.equals(lpparam.packageName) && ClassUtil.PACKAGE_NAME.equals(lpparam.processName)) {
            self = this;
            // 提前在锁内落标志：现代/传统回调可能并发或重复触发，
            // 旧写法在方法末尾才置位，竞态下会重复执行整套 hook 与初始化
            synchronized (ApplicationHook.class) {
                if (hooked) {
                    return;
                }
                hooked = true;
            }
            classLoader = lpparam.classLoader;
            // 持锁标记「宿主主进程在运行」：模块 App 删账号前靠它判断，
            // 宿主活着的时候不能删（注入进程会把账号目录立刻写回来）
            FileUtil.acquireHostLock();
            // 兜底：若 onModuleLoaded 未先行打印（理论上不会），这里补上加载起点标记，
            // 保证每个主进程加载周期有且仅有一条"模块初始化开始"
            if (!initStartLogged) {
                initStartLogged = true;
                Log.i("模块初始化开始");
            }

            try {
                XHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        initializeHostContext((Context) param.args[0]);
                        super.afterHookedMethod(param);
                    }
                });
                Log.i(TAG, "hook Application.attach installed");
            } catch (Throwable t) {
                // 首枚 Hook 失败不能跳过其余 Hook；目标 Service.onCreate 会补做宿主初始化。
                Log.err(TAG, "hook Application.attach err, waiting for service fallback:", t);
            }
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.nebulaappproxy.api.rpc.H5AppRpcUpdate", classLoader, "matchVersion", classLoader.loadClass(ClassUtil.H5PAGE_NAME), Map.class, String.class, XC_MethodReplacement.returnConstant(false));
            } catch (Throwable t) {
                Log.err(TAG, "hook matchVersion err:", t);
            }
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.quinox.LauncherActivity", classLoader, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        // 用账号服务判定登录账号：切号刚生效时社交服务 getUserId() 还没刷新，
                        // 用它会误判成「用户已切换」→ 触发整轮重载 → 打断正在进行的切号
                        String targetUid = resolveLoggedUid();
                        if (targetUid == null) {
                            Log.record("用户未登录");
                            Toast.show("用户未登录");
                            return;
                        }
                        if (!init) {
                            // 重载在后台线程执行，加载成功后会自行置 init=true；此处无需依赖返回值
                            initHandler(true);
                            return;
                        }
                        String currentUid = UserIdMap.getCurrentUid();
                        if (!targetUid.equals(currentUid)) {
                            if (currentUid != null) {
                                Handler handler = ApplicationHook.getMainHandler();
                                if (handler == null) {
                                    // Service onCreate hook 尚未跑完（此时 service/context 也未就绪），
                                    // 丢给下一次 onResume 或加载完成后的流程，不在这里 NPE
                                    Log.record("跳过用户切换处理：mainHandler 尚未就绪");
                                    return;
                                }
                                handler.postDelayed(() -> {
                                    Log.record("用户已切换");
                                    Toast.show("用户已切换");
                                    initHandler(true);
                                }, 1000);
                                return;
                            }
                            UserIdMap.initUser(resolveLoggedUid());
                        }
                        if (offline) {
                            offline = false;
                            execHandler();
                            ((Activity) param.thisObject).finish();
                            Log.i(TAG, "Activity reLogin");
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook login err:", t);
            }
            // 只有兜底走 alipays:// 时才会创建这个中转页，设透明主题减轻闪烁。
            // 不要靠改窗口尺寸/alpha 隐藏它：自由窗口下边界由系统按任务计算，压不住；
            // 残留的 alpha=0 窗口盖在主界面上就是黑屏。
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.quinox.SchemeLauncherActivity", classLoader, "onCreate", android.os.Bundle.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (param.thisObject instanceof Activity) {
                                ((Activity) param.thisObject).setTheme(android.R.style.Theme_Translucent_NoTitleBar);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook SchemeLauncherActivity err:", t);
            }
            // 连续打开不同好友时，小程序容器会在同一 task 里叠出多个实例，
            // 返回就会退回上一个好友页。容器本身没有重写 onCreate，这里挂 Activity.onCreate 再按类名筛。
            try {
                XHelpers.findAndHookMethod("android.app.Activity", classLoader, "onCreate", android.os.Bundle.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (!(param.thisObject instanceof Activity)) {
                                return;
                            }
                            Activity activity = (Activity) param.thisObject;
                            if (!PROFILE_CONTAINER_CLASS.equals(activity.getClass().getName())) {
                                return;
                            }
                            handleProfileContainer(activity);
                        } catch (Throwable th) {
                            Log.err(TAG, "handleProfileContainer err:", th);
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook CSGAPushActivity err:", t);
            }
            // 体育乐游记只隐去模块自己发起的 H5 容器；arm/running 之外不碰用户窗口。
            try {
                XHelpers.findAndHookMethod("android.app.Instrumentation", classLoader,
                        "callActivityOnResume", Activity.class, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                io.github.daqinshihuang.sesame.model.task.sesameSports.SesameSportsWindow
                                        .applyIfArmed((Activity) param.args[0]);
                            }

                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                Activity activity = (Activity) param.args[0];
                                io.github.daqinshihuang.sesame.model.task.sesameSports.SesameSportsWindow
                                        .reinforce(activity);
                                io.github.daqinshihuang.sesame.model.task.sesameSports.SesameSportsWindow
                                        .reinforceDelayed(activity);
                            }
                        });
            } catch (Throwable t) {
                Log.err(TAG, "hook invisible sports h5 err:", t);
            }
            // 模块 App 点击好友时会把目标好友落盘并立刻拉起支付宝。
            // 这里在支付宝任意页面 resume 时消费该标记，热启动/冷启动都能在第一帧就跳走，
            // 不必再靠模块 App 延迟发广播（那 2.5s 的等待就是延迟的来源）。
            try {
                XHelpers.findAndHookMethod("android.app.Activity", classLoader, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (param.thisObject instanceof Activity) {
                                checkPendingProfile((Activity) param.thisObject);
                            }
                        } catch (Throwable th) {
                            Log.err(TAG, "checkPendingProfile in onResume err:", th);
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook Activity.onResume err:", t);
            }
            // 支付宝以小窗/分屏形态在前台时，被模块 App 拉起只是抢到窗口焦点，不会重新走 onResume，
            // 标记就没人消费，最后落到兜底广播——那条路要在后台任务里启动页面，系统必补一个中转页。
            // 焦点到手就消费，此时支付宝已经在前台，跳转就是普通的前台启动。
            try {
                XHelpers.findAndHookMethod("android.app.Activity", classLoader, "onWindowFocusChanged", boolean.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (!(param.thisObject instanceof Activity) || param.args.length == 0) {
                                return;
                            }
                            if (!Boolean.TRUE.equals(param.args[0])) {
                                return;
                            }
                            checkPendingProfile((Activity) param.thisObject);
                        } catch (Throwable th) {
                            Log.err(TAG, "checkPendingProfile in onWindowFocusChanged err:", th);
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook Activity.onWindowFocusChanged err:", t);
            }
            try {
                XHelpers.findAndHookMethod("android.app.Service", classLoader, "onCreate", new XC_MethodHook() {

                    @SuppressLint({"WakelockTimeout", "UnsafeDynamicallyLoadedCode"})
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        // 1. 获取目标 Service 实例（appService 是 Service 子类，也是 Context 类型）
                        Service appService = (Service) param.thisObject;
                        if (!ClassUtil.CURRENT_USING_SERVICE.equals(appService.getClass().getCanonicalName())) {
                            return;// 非目标 Service，直接返回，保障只处理支付宝前台服务
                        }

                        // 2. 兜底赋值全局 context（对应 Kotlin appContext 的二次赋值）
                        context = appService.getApplicationContext(); // 获取应用全局上下文，更新全局变量
                        service = appService; // 存储 Service 实例，供后续复用

                        // Application.attach Hook 注册失败或回调被错过时，目标 Service 仍保证完整初始化。
                        initializeHostContext(context);

                        // 3. 调用 registerBroadcastReceiver，传入参数 Context（appService）
                        // 这里的 appService 就是对应 Kotlin registerBroadcastReceiver(appContext!!) 的参数
                        registerBroadcastReceiver(appService);

                        // 主动通知 App 本模块已被 LSPosed 启用并注入支付宝，用于显示「已激活」
                        // 广播失败会导致 UI 迟迟显示「未激活」，sendStatusBroadcast 内部已记日志
                        sendStatusBroadcast(appService);

                        context = appService.getApplicationContext();
                        service = appService;
                        mainHandler = new Handler(Looper.getMainLooper());
                        mainTask = BaseTask.newInstance("MAIN_TASK", new Runnable() {

                            private volatile long lastExecTime = 0;

                            @Override
                            public void run() {
                                int checkInterval = 0;
                                try {
                                    checkInterval = BaseModel.getCheckInterval().getValue();
                                    if (!init) {
                                        return;
                                    }
                                    // 自动切号：切号中/轮次等待中不再启动新一轮任务
                                    if (AccountSwitchController.isPaused()) {
                                        Log.record("自动切号中，暂停任务执行");
                                        return;
                                    }
                                    /*
                                     * 轮次等待期间：常态保持账号已经切回来了，
                                     * 要停着等「切号轮次间隔」再开始下一轮 ——
                                     * 这里不能让它按执行间隔自己跑一轮，
                                     * 否则「切回常态账号 → 又执行一次任务」。
                                     * <p>这一轮不跑任务，但要排上下一跳，
                                     * 否则任务链会断。
                                     */
                                    /*
                                     * 跨账号执行进行中：当前账号的任务不该起跑。
                                     * <p>这时支付宝可能正停在别的账号上，
                                     * 按当前账号跑一遍等于跑在了错误的账号上。
                                     */
                                    if (AccountSwitchController.isCrossAccountBusy()) {
                                        Log.record("跨账号执行中，暂不执行任务");
                                        execDelayedHandler(checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL);
                                        // 本轮不跑任务 ⇒ 没人刷新通知正文，会一直停在「启动中」
                                        NotificationUtil.updateIdleText(System.currentTimeMillis()
                                                + (checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL));
                                        return;
                                    }
                                    if (AccountSwitchController.isRoundWaiting()) {
                                        Log.record("轮次等待中，暂不执行任务");
                                        execDelayedHandler(checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL);
                                        /*
                                         * 这一轮不跑任务 ⇒ 没有任何模块任务起跑/收尾 ⇒
                                         * trackTaskStart/trackTaskEnd 不会被触发 ⇒
                                         * updateLastExecText() 也就不会被调用，
                                         * 通知正文会一直停在 runInit 里写下的「启动中」。
                                         * <p>这里显式写一次「等待执行 + 下次执行」。
                                         * 下次执行时间用轮次到期时刻而不是排期里的执行间隔：
                                         * 轮次等待中真正开始下一轮的时刻是 resumeAt。
                                         */
                                        NotificationUtil.updateIdleText(
                                                AccountSwitchController.getRoundResumeAt());
                                        return;
                                    }
                                    Log.record("应用版本：" + alipayVersion.getVersionString());
                                    Log.record("模块版本：" + modelVersion);
                                    Log.record("开始执行");
                                    /*
                                     * 跨天重置放在所有「跳过本轮」分支之前：
                                     * 启动风暴保护或执行间隔过短都会直接 return，若把 updateDay() 留在后面，
                                     * 跨天后的第一轮恰好被跳过时，当天的每日标记/计数就不会重置，
                                     * 任务会继续按「今日已达上限」跳过，看起来像功能失效。
                                     */
                                    updateDay();
                                    if (lastExecTime + 2000 > System.currentTimeMillis()) {
                                        Log.record("执行间隔较短，跳过执行");
                                        execDelayedHandler(checkInterval);
                                        // 同上：跳过的一轮没有任何任务起跑，通知会卡在「启动中」
                                        NotificationUtil.updateIdleText(System.currentTimeMillis()
                                                + Math.max(checkInterval, FALLBACK_INTERVAL));
                                        return;
                                    }
                                    /*
                                     * 启动风暴保护：恢复别的版本配置后，宿主可能被反复拉起（几秒一次）。
                                     * 这时再叠加自动执行/保活唤醒只会让重启更快，先跳过一轮再恢复正常。
                                     */
                                    if (bootStormDetected) {
                                        Log.record("启动保护：宿主 " + (BOOT_STORM_WINDOW_MS / 60_000)
                                                + " 分钟内已启动 " + bootStormCount + " 次，本轮跳过自动执行（下一轮自动恢复）");
                                        bootStormDetected = false;
                                        execDelayedHandler(checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL);
                                        NotificationUtil.updateIdleText(System.currentTimeMillis()
                                                + (checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL));
                                        return;
                                    }
                                    /*
                                     * 用支付宝账号服务判定登录账号，不用社交服务的 getUserId()：
                                     * 切号刚生效时社交服务还没刷新，两者会短暂不一致，
                                     * 于是这里会误判成「用户变了」→ 拉起登录页 + 置 offline，
                                     * 切号流程被当场打断，账号就在两个之间反复横跳。
                                     */
                                    String targetUid = resolveLoggedUid();
                                    String currentUid = UserIdMap.getCurrentUid();
                                    if (targetUid == null || currentUid == null) {
                                        Log.record("用户为空，放弃执行");
                                        // 切号过程中登录态正在变动，读不到属正常，等切号流程接管
                                        if (!AccountSwitchController.isPaused()) {
                                            reLogin();
                                        }
                                        return;
                                    }
                                    if (!targetUid.equals(currentUid)) {
                                        Log.record("开始切换用户");
                                        // 切号过程中两个 uid 本来就会短暂不一致，别去拉登录页打断切号
                                        if (!AccountSwitchController.isPaused()) {
                                            Toast.show("开始切换用户");
                                            reLogin();
                                        }
                                        return;
                                    }
                                    // 本轮 check 的起点单独留一份：waitTime 只依赖它，不再依赖会被后续重写的 lastExecTime
                                    long checkStartTimestamp = System.currentTimeMillis();
                                    lastExecTime = checkStartTimestamp;
                                    try {
                                        AntMemberRpcCall.CheckResult checkResult = probeLoginState(checkStartTimestamp);
                                        if (checkResult == AntMemberRpcCall.CheckResult.NETWORK_UNAVAILABLE) {
                                            /*
                                             * 网络不可用：这是临时故障，不是登录态失效。
                                             * 此时若去 reLogin()，会拉起支付宝登录页，
                                             * 而登录页自己发请求同样失败 →
                                             * 用户看到「连接失败，请确认网络设置」弹窗，
                                             * 且登录页 onResume 又会重新起跑 → 死循环。
                                             * 故这里只记日志并排下一跳，等网络恢复后重试。
                                             */
                                            Log.record("执行失败：网络不可用#不重登，等网络恢复后重试");
                                            handleNetworkUnavailable();
                                            return;
                                        }
                                        if (checkResult == AntMemberRpcCall.CheckResult.NEEDS_LOGIN) {
                                            Log.record("执行失败：检查未通过#登录态失效（网络已确认可用，二次探活仍失败）");
                                            reLogin();
                                            return;
                                        }
                                        reLoginCount.set(0);
                                        // 网络恢复过来了：网络类重试计数清零，下次再断网从头计
                                        networkUnavailableRetryCount = 0;
                                        networkReadyRetryCount = 0;
                                        // 普通轮次也要持有 WiFi 锁；仍有模块运行时释放任务会自动续期
                                        acquireWifiLock();
                                        releaseWifiLockLater(WAKEUP_WIFI_LOCK_HOLD_MS);
                                    } catch (InterruptedException | ExecutionException e) {
                                        // 切号/重载会中断本线程（stopTask 里 old.interrupt()），
                                        // 这属于正常收尾，不能当成"检查失败"去拉起登录页：
                                        // 登录页会打断切号流程，表现为切号频繁失败。
                                        if (AccountSwitchController.isPaused()) {
                                            Log.record("自动切号中，结束本轮检查");
                                            return;
                                        }
                                        Log.record("执行失败：检查中断");
                                        reLogin();
                                        return;
                                    } catch (Exception e) {
                                        Log.record("执行失败：检查异常");
                                        reLogin();
                                        Log.printStackTrace(TAG, e);
                                        return;
                                    }
                                    TaskCommon.update();
                                    ModelTask.startAllTask(false);
                                    AccountSwitchController.onTasksStarted();
                                    lastExecTime = System.currentTimeMillis();

                                    try {
                                        List<String> execAtTimeList = BaseModel.getExecAtTimeList().getValue();
                                        if (execAtTimeList != null) {
                                            Calendar lastExecTimeCalendar = TimeUtil.getCalendarByTimeMillis(lastExecTime);
                                            Calendar nextExecTimeCalendar = TimeUtil.getCalendarByTimeMillis(lastExecTime + checkInterval);
                                            for (String execAtTime : execAtTimeList) {
                                                Calendar execAtTimeCalendar = TimeUtil.getTodayCalendarByTimeStr(execAtTime);
                                                if (execAtTimeCalendar != null && lastExecTimeCalendar.compareTo(execAtTimeCalendar) < 0 && nextExecTimeCalendar.compareTo(execAtTimeCalendar) > 0) {
                                                    Log.record("设置定时执行:" + execAtTime);
                                                    execDelayedHandler(execAtTimeCalendar.getTimeInMillis() - lastExecTime);
                                                    FileUtil.clearLog();
                                                    return;
                                                }
                                            }
                                        }
                                    } catch (Exception e) {
                                        Log.err(TAG, "execAtTime err:", e);
                                    }

                                    // 只收能量窗口内要高频重收，不能按执行间隔整段跳过窗口
                                    execDelayedHandler(getNextInterval(checkInterval));
                                    FileUtil.clearLog();
                                } catch (Exception e) {
                                    Log.record("执行异常:");
                                    Log.printStackTrace(e);
                                } finally {
                                    // 单链之下"本轮没人排期"就等于永久停摆：兜住 !init、各处 return 与未捕获异常
                                    if (!tickScheduled) {
                                        execDelayedHandler(checkInterval > 0 ? checkInterval : FALLBACK_INTERVAL);
                                    }
                                }
                            }
                        });
                        dayCalendar = Calendar.getInstance();
                        Statistics.load();
                        FriendWatch.load();
                        if (initHandler(true)) {
                            init = true;
                        }
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook service onCreate err:", t);
            }
            try {
                XHelpers.findAndHookMethod("android.app.Service", classLoader, "onDestroy", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Service service = (Service) param.thisObject;
                        if (!ClassUtil.CURRENT_USING_SERVICE.equals(service.getClass().getCanonicalName())) {
                            return;
                        }
                        Log.record("支付宝前台服务被销毁");
                        NotificationUtil.updateStatusText("支付宝前台服务被销毁");
                        destroyHandler(true);
                        FriendWatch.unload();
                        Statistics.unload();
                        // 前台服务已销毁，紧接着要跑一轮，否则白等一个查询间隔
                        restartSelf(true);
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook service onDestroy err:", t);
            }
            // ---- 宿主的前后台询问：默认谎报"在前台"，唯独风控/滑块链路在真实后台时如实回答 ----
            // 一律谎报能让后台 H5/RPC 跑起来，但滑块会被判定为可展示、后台又拿不到窗口，
            // 验证流程死等用户滑动，切回支付宝即卡死。所以先 callOriginal 取真值，
            // 只有"真在后台 + 询问方是风控/滑块"才说实话。
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackground", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(answerInBackgroundQuestion(param));
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook FgBgMonitorImpl method 1 err:", t);
            }
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackground", boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(answerInBackgroundQuestion(param));
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook FgBgMonitorImpl method 2 err:", t);
            }
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.common.fgbg.FgBgMonitorImpl", classLoader, "isInBackgroundV2", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(answerInBackgroundQuestion(param));
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook FgBgMonitorImpl method 3 err:", t);
            }
            try {
                XHelpers.findAndHookMethod("com.alipay.mobile.common.transport.utils.MiscUtils", classLoader, "isAtFrontDesk", classLoader.loadClass("android.content.Context"), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(answerAtFrontDeskQuestion(param));
                    }
                });
            } catch (Throwable t) {
                Log.err(TAG, "hook MiscUtils err:", t);
            }
            Log.i(TAG, "load success: " + lpparam.packageName + " proc=" + lpparam.processName + " hooked=" + hooked);
        }
    }

    /**
     * 初始化依赖宿主 Context 的功能。正常由 Application.attach 触发；若该 Hook 注册失败或回调
     * 已经错过，则由 RuntimePowerService.onCreate 兜底，避免整个模块只剩一条初始化起点日志。
     */
    private void initializeHostContext(Context baseContext) {
        if (baseContext == null || !hostContextInitialized.compareAndSet(false, true)) {
            return;
        }
        context = baseContext;
        // 尽早探测共享存储：Android 17 上宿主可能整体读写不了
        // Android/media/<宿主>/sesame-F，探测失败要在任何日志/配置读写之前切到私有目录
        try {
            FileUtil.initSharedStorage(context);
        } catch (Throwable t) {
            Log.err(TAG, "initSharedStorage err:", t);
        }
        try {
            alipayVersion = new AlipayVersion(context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName);
        } catch (Throwable t) {
            // 版本读取失败不应阻断与版本无关的核心 Hook；需要旧版分支的功能仍按默认新版处理。
            Log.err(TAG, "read host version err:", t);
        }
        try {
            AlipayMiniMarkHelper.init(classLoader);
            AuthCodeHelper.init(classLoader);
            // 抓包 Hook 要遍历并 hook 30 多个宿主网络类，是冷启动同步路径上最重的一段；
            // 它只服务调试，默认关闭，因此推迟到启动完成之后，且关闭时连装都不装。
            // 验证码 Hook 只有几个框架类方法，安装开销很小，保持同步以保证首屏弹窗就能处理。
            scheduleDeferredCaptureHook();
            // 启动时不再调 getAuthCode：返回值被丢弃，且在当前版本必然失败（facade 为 null）
            installFeatureHooks();
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#initializeHostContext", t);
        }
    }

    /**
     * 延迟安装抓包 Hook：开关打开时模块 App 的 reloadConfig 会立即补装，不必重启支付宝；
     * 这里只负责「重启时开关本来就没关」的场景，并把安装挪出冷启动路径。
     */
    private void scheduleDeferredCaptureHook() {
        if (!miniDebugEnabled()) {
            return;
        }
        long delay = DevicePerf.deferredHookDelayMs(context);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (!miniDebugEnabled()) {
                    return;
                }
                MiniProgramCaptureHook.install(classLoader, processName, ApplicationHook::miniDebugEnabled);
                ensureDeferredNetworkHook();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#延迟安装抓包 Hook", t);
            }
        }, delay);
    }

    private static void setWakenAtTimeAlarm() {
        try {
            // 闹钟口令由令牌派生，令牌没解析出来时排出去的 PendingIntent 一定通不过校验，
            // 到点才发现等于整轮唤醒白等：这里先补一次解析，仍取不到就干脆不排。
            if (alarmNonce() == null) {
                resolveHttpToken();
            }
            if (alarmNonce() == null) {
                Log.record("定时唤醒未设置#令牌不可用，闹钟口令无法派生");
                return;
            }
            unsetWakenAtTimeAlarm();
            try {
                PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 0, alarmIntent(), getPendingIntentFlag());
                Calendar calendar = Calendar.getInstance();
                calendar.add(Calendar.DAY_OF_MONTH, 1);
                calendar.set(Calendar.HOUR_OF_DAY, 0);
                calendar.set(Calendar.MINUTE, 0);
                calendar.set(Calendar.SECOND, 0);
                calendar.set(Calendar.MILLISECOND, 0);
                if (setAlarmTask(calendar.getTimeInMillis(), pendingIntent)) {
                    alarm0Pi = pendingIntent;
                }
            } catch (Exception e) {
                Log.err(TAG, "setWakenAt0 err:", e);
            }
            List<String> wakenAtTimeList = BaseModel.getWakenAtTimeList().getValue();
            if (wakenAtTimeList != null && !wakenAtTimeList.isEmpty()) {
                Calendar nowCalendar = Calendar.getInstance();
                // 从 0 开始：原实现从下标 1 起，第一个唤醒时刻永远不注册（只配一个时刻时整体失效）。
                // request code 用 seq(1..n) 而不是下标：0 已被上面的 00:00 闹钟占用，
                // 复用同一个 request code 会让两个 PendingIntent 互相顶掉
                for (int i = 0, len = wakenAtTimeList.size(); i < len; i++) {
                    try {
                        int seq = i + 1;
                        String wakenAtTime = wakenAtTimeList.get(i);
                        Calendar wakenAtTimeCalendar = TimeUtil.getTodayCalendarByTimeStr(wakenAtTime);
                        if (wakenAtTimeCalendar != null) {
                            if (wakenAtTimeCalendar.compareTo(nowCalendar) > 0) {
                                PendingIntent wakenAtTimePendingIntent = PendingIntent.getBroadcast(context, seq, alarmIntent(), getPendingIntentFlag());
                                if (setAlarmTask(wakenAtTimeCalendar.getTimeInMillis(), wakenAtTimePendingIntent)) {
                                    String wakenAtTimeKey = seq + "|" + wakenAtTime;
                                    wakenAtTimeAlarmMap.put(wakenAtTimeKey, wakenAtTimePendingIntent);
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.err(TAG, "setWakenAtTime err:", e);
                    }
                }
            }
        } catch (Exception e) {
            Log.err(TAG, "setWakenAtTimeAlarm err:", e);
        }
    }

    private static void unsetWakenAtTimeAlarm() {
        try {
            for (Map.Entry<String, PendingIntent> entry : wakenAtTimeAlarmMap.entrySet()) {
                try {
                    String wakenAtTimeKey = entry.getKey();
                    PendingIntent wakenAtTimePendingIntent = entry.getValue();
                    if (unsetAlarmTask(wakenAtTimePendingIntent)) {
                        wakenAtTimeAlarmMap.remove(wakenAtTimeKey);
                    }
                } catch (Exception e) {
                    Log.err(TAG, "unsetWakenAtTime err:", e);
                }
            }
            try {
                if (unsetAlarmTask(alarm0Pi)) {
                    alarm0Pi = null;
                }
            } catch (Exception e) {
                Log.err(TAG, "unsetWakenAt0 err:", e);
            }
        } catch (Exception e) {
            Log.err(TAG, "unsetWakenAtTimeAlarm err:", e);
        }
    }

    @SuppressLint("WakelockTimeout")
    /**
     * 切换账号 / 首启的重载入口：这里只做需要 UI 反馈的快速前置检查，
     * 文件 IO、配置反序列化、装 Hook 等重活交给 {@link #runInit} 在后台线程跑，否则主线程会卡死。
     */
    private Boolean initHandler(Boolean force) {
        return initHandler(force, true);
    }

    /**
     * @param exec 重载后是否紧接着跑一轮。配置保存触发的重载传 false，但仍要排下一跳，
     *             否则重载清掉旧排期后任务链就断了。
     */
    private Boolean initHandler(Boolean force, boolean exec) {
        if (service == null) {
            return false;
        }
        /*
         * 切号过程中不重载：切号自己会走一次 initialize()，
         * 这里再重载一遍会把刚切入的账号又刷一次，
         * 而且重载不判 paused，会在切号中途把流程打断（账号来回横跳）。
         */
        if (force && AccountSwitchController.isPaused()) {
            Log.record("自动切号中，跳过配置重载");
            return false;
        }
        // 快速前置检查：未登录 / 无闹钟权限，留在调用线程同步返回（Toast 内部已切主线程，后台调用也安全）
        if (force) {
            // 同样用账号服务判定：切号瞬间社交服务可能返回 null 或旧值，
            // 那会让 initialize() 直接失败 → 切号被判失败 → 走 resume() 兜底 → 再次重载并弹登录页
            String userId = resolveLoggedUid();
            if (userId == null) {
                Log.record("用户未登录");
                Toast.show("用户未登录");
                return false;
            }
            if (!PermissionUtil.checkAlarmPermissions()) {
                Log.record("支付宝无闹钟权限");
                mainHandler.postDelayed(() -> {
                    if (!PermissionUtil.checkOrRequestAlarmPermissions(context)) {
                        android.widget.Toast.makeText(context, "请授予支付宝使用闹钟权限", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }, 2000);
                return false;
            }
        }
        // 主线程调用则丢到后台线程执行，避免卡 UI；广播重启等已在后台线程的场景直接同步执行
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (initializing) {
                return false;
            }
            initializing = true;
            final Boolean f = force;
            new Thread(() -> runInit(f, exec), "Sesame-InitHandler").start();
            return null;
        }
        return runInit(force, exec);
    }

    /** 令牌是 32 字节随机数的十六进制串；只有符合这个形状的旧文件内容才继承 */
    private static final java.util.regex.Pattern HTTP_TOKEN_PATTERN =
            java.util.regex.Pattern.compile("[0-9a-f]{64}");

    /** 支付宝 userId 是纯数字；它会拼进 alipays:// 查询串，必须挡住其它字符 */
    private static final java.util.regex.Pattern USER_ID_PATTERN =
            java.util.regex.Pattern.compile("[0-9]{1,32}");

    /**
     * 本地 HTTP 鉴权令牌：首次生成后落在宿主私有目录并复用。
     * <p>读写失败返回空串：空令牌在 {@link BaseHandler#verifyToken} 里是拒绝，宁可服务不可用。
     */
    private static String resolveHttpToken() {
        // 缓存命中直接返回：激活广播要在 Service.onCreate 里发，那时 runInit 还没跑，
        // 不在这里先解析一次，回包就会缺令牌而被 App 当成伪造消息丢掉
        String cached = httpToken;
        if (cached != null) {
            return cached;
        }
        try {
            FileUtil.initPrivateDirectory(context);
            java.io.File tokenFile = FileUtil.getHttpTokenFile();
            String token = FileUtil.readFromFile(tokenFile).trim();
            if (!isHttpToken(token)) {
                // 升级后首次启动：把共享目录里的旧令牌搬进私有目录。值保持不变，
                // PC 侧已经保存的令牌继续有效。
                String legacy = FileUtil.readFromFile(FileUtil.getLegacyHttpTokenFile()).trim();
                token = isHttpToken(legacy) ? legacy : randomHttpToken();
                if (!FileUtil.write2File(token, tokenFile)) {
                    Log.record("HTTP 鉴权令牌写入失败，本次不启动 HTTP 服务");
                    return "";
                }
                Log.record("已生成 HTTP 鉴权令牌（存于私有目录 http_token.txt）");
            }
            syncLegacyHttpToken(token);
            // 配对通道与闹钟 nonce 都要用同一个值：缓存下来，避免每次广播都读一次私有文件
            httpToken = token;
            return token;
        } catch (Throwable t) {
            Log.err(TAG, "resolveHttpToken err:", t);
        }
        return "";
    }

    /**
     * 共享目录里的令牌副本与「抓包记录」开关同生共死：开着写、关着删。
     * <p>抓包开关本身就是 /debugHandler 的门禁，「PC 需要令牌」和「调试模式打开」是同一件事；
     * 读路径只认私有目录，副本被改写不影响鉴权。
     */
    private static void syncLegacyHttpToken(String token) {
        if (!Boolean.TRUE.equals(AppConfig.INSTANCE.getEnableDebugLog())) {
            removeMirrorTokenFile();
            return;
        }
        java.io.File mirrorFile = FileUtil.getLegacyHttpTokenFile();
        if (!token.equals(FileUtil.readFromFile(mirrorFile).trim())) {
            if (FileUtil.write2File(token, mirrorFile)) {
                Log.record("调试模式已开启，令牌副本：" + mirrorFile);
            } else {
                Log.error("令牌副本写入失败：" + mirrorFile);
            }
        }
    }

    /** 删掉共享目录里的令牌副本：不存在是正常情况，删除失败记一条错误日志 */
    private static void removeMirrorTokenFile() {
        java.io.File mirrorFile = FileUtil.getLegacyHttpTokenFile();
        if (mirrorFile.exists() && !mirrorFile.delete()) {
            Log.error("共享目录令牌副本删除失败：" + mirrorFile);
        }
    }

    private static boolean isHttpToken(String token) {
        return token != null && HTTP_TOKEN_PATTERN.matcher(token).matches();
    }

    private static String randomHttpToken() {
        byte[] raw = new byte[32];
        new java.security.SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /**
     * 真正执行重载，必须在非主线程调用（UI 提示已内部切回主线程）。
     * <p>synchronized 防止切号与首启 / 广播重启并发触发重复初始化。
     */
    private synchronized Boolean runInit(Boolean force, boolean exec) {
        checkBootStormOnce();
        destroyHandler(force);
        // destroyHandler 只是通知旧模型线程作废，它们要到下一个检查点才真正退出。
        // 这里等它们退完再建新模型，否则新旧两代任务会同时跑 ——
        // 切号时就是「上一个账号的收尾动作」与「新账号的任务」重叠。
        if (!ModelTask.waitForAllTaskStopped(TASK_STOP_WAIT_MILLIS)) {
            Log.record("旧任务未在 " + (TASK_STOP_WAIT_MILLIS / 1000) + " 秒内退出，继续重载");
        }
        try {
            if (force) {
                // 用账号服务取登录账号：切号后社交服务 getUserId() 可能还没刷新，
                // 拿它去加载配置会把上一个账号的配置加载进来
                String userId = resolveLoggedUid();
                if (userId == null) {
                    Log.record("用户未登录");
                    Toast.show("用户未登录");
                    return false;
                }

                //调用 startIfNeeded 方法，参数与 Kotlin 保持一致
                // 首选 8080，被占用时内部自动改用 18081/18082，并把实际端口记下来给模块 App
                httpPort = ModuleHttpServerManager.getInstance().startIfNeeded(8080, resolveHttpToken(), processName, "com.eg.android.AlipayGphone");

                UserIdMap.initUser(userId);
                Model.initAllModel();
                ConfigV2.load(userId);
                // 验证/账号限制 Hook：配置加载后按最新的全局开关再装一次
                // （开关在公共配置文件里，不随账号配置走，这里保证改开关后重载配置即可生效）
                installFeatureHooks();
                // 自动切号：启动调度器，并在后台线程同步支付宝登录账号
                // （反射调用支付宝服务不能在主线程做，否则会卡住宿主）
                AccountSwitchController.configure(accountSwitchHost);
                AccountSwitchController.requestAccountSync();
                // 双向守护：支付宝进程按公共配置定时拉起钉钉（钉钉侧由 DdHostEntry 保活支付宝）
                startKeepAliveRimet();

                boolean enableModule = Model.getModel(BaseModel.class).getEnableField().getValue();
                if (!enableModule) {
                    Log.record("芝麻粒-F已关闭（配置-基础-模块开关）");
                    Toast.show("芝麻粒-F已关闭，请到配置-基础中开启");
                    return false;
                }
                if (io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getBatteryPerm() && !init && !PermissionUtil.checkBatteryPermissions()) {
                    Log.record("支付宝无始终在后台运行权限");
                    mainHandler.postDelayed(() -> {
                        if (!PermissionUtil.checkOrRequestBatteryPermissions(context)) {
                            android.widget.Toast.makeText(context, "请授予支付宝终在后台运行权限", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }, 2000);
                }
                if (AppConfig.INSTANCE.getNewRpc()) {
                    rpcBridge = new NewRpcBridge();
                } else {
                    rpcBridge = new OldRpcBridge();
                }
                rpcBridge.load();
                rpcVersion = rpcBridge.getVersion();
                if (BaseModel.getStayAwake().getValue()) {
                    try {
                        PowerManager pm = (PowerManager) service.getSystemService(Context.POWER_SERVICE);
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, service.getClass().getName());
                        wakeLock.acquire();
                    } catch (Throwable t) {
                        Log.printStackTrace(t);
                    }
                }
                setWakenAtTimeAlarm();
                installRpcRecordHook();
                // 捕获宿主 mtopsdk 实例供 MtopSender 复用(芝麻狗/体育乐游记等); capture 常驻,
                // 仅请求/响应明文 dump 受「抓包记录」开关门控, 避免刷屏
                installMtopDumpHooks(classLoader);
                NotificationUtil.start(service);
                CaptchaHook.setupHook(classLoader);
                Model.bootAllModel(classLoader);
                Status.load();
                TokenConfig.load();
                updateDay();
                BaseModel.initData();
                BaseModel.initRpcRequest();
                Log.record("自动切号登录：" + (AccountSwitchConfig.isAccountSwitchEnabled() ? "已开启" : "已关闭")
                        + "，切号间隔：" + AccountSwitchConfig.getAccountSwitchIntervalMinutes() + " 分钟"
                        + "，轮次间隔：" + AccountSwitchConfig.getAccountSwitchRoundIntervalMinutes() + " 分钟"
                        + "，账号数：" + AccountSwitchConfig.getAccountSwitchAccounts().size());
                Toast.show("芝麻粒-F已启用");
                init = true;
            }
            offline = false;
            if (exec) {
                AccountSwitchController.onRunResumed(resolveLoggedUid());
                execHandler();
                /*
                 * 轮次等待中的兜底：这一轮不会跑任务，没人刷新通知正文，
                 * 状态栏会停在 runInit 里写下的「启动中」。
                 * MAIN_TASK 线程起跳后也会写一次（那里写得更准），
                 * 这里只是防止线程没抢到执行槽时正文一直停在「启动中」。
                 */
                refreshRoundWaitingNotice();
            } else {
                // 只重载、不执行：但仍要排上下一跳——destroyHandler 已把旧排期清掉，
                // 不补一条的话任务链就断了，之后无论等多久都不会再跑
                execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), FALLBACK_INTERVAL));
                // 重载会重建通知（stop + start），而这一轮不跑任务、没人再刷新正文，
                // 状态栏会停在没有文字的空通知上；这里补一次，写上下次执行时间
                // 轮次等待中要用轮次到期时刻：那才是下一轮真正开跑的时刻，
                // 用执行间隔排出来的时刻会偏早
                if (AccountSwitchController.isRoundWaiting()) {
                    NotificationUtil.updateIdleText(AccountSwitchController.getRoundResumeAt());
                } else {
                    NotificationUtil.updateIdleText();
                }
                Log.record("配置已重载#未触发执行，下一跳按间隔排队");
            }
            return true;
        } catch (Throwable th) {
            Log.err(TAG, "startHandler err:", th);
            Toast.show("芝麻粒-F加载失败");
            // 初始化异常（配置解析、钩子安装、模型初始化等）不能让任务链断掉：
            // 补一条兜底排期，否则要等用户手动重开支付宝才会再跑，这一轮之前的执行就白做了。
            try {
                execDelayedHandler(FALLBACK_INTERVAL);
                Log.record("初始化异常，已安排 " + (FALLBACK_INTERVAL / 1000) + " 秒后重试");
            } catch (Throwable ignored) {
            }
            return false;
        } finally {
            // 无论成功/失败/未登录，都复位守卫，允许后续（如切号）再次触发重载
            initializing = false;
        }
    }

    /**
     * 安装抓包钩子（请求 + 返回各一个），开关为「抓包记录」。
     * <p>老接口没有 RpcBridgeExtension.rpc，故要求「最新接口」开着；重复调用不叠加 hook。
     */
    private static synchronized void installRpcRecordHook() {
        if (!AppConfig.INSTANCE.getEnableDebugLog()) {
            return;
        }
        if (!AppConfig.INSTANCE.getNewRpc()) {
            Log.i(TAG, "抓包需要开启「最新接口」，已跳过");
            return;
        }
        if (rpcRequestUnhook != null || rpcResponseUnhook != null) {
            return;
        }
        try {
            rpcRequestUnhook = XHelpers.findAndHookMethod("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension", classLoader, "rpc", String.class, boolean.class, boolean.class, String.class, classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), String.class, classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), boolean.class, boolean.class, int.class, boolean.class, String.class, classLoader.loadClass("com.alibaba.ariver.app.api.App"), classLoader.loadClass("com.alibaba.ariver.app.api.Page"), classLoader.loadClass("com.alibaba.ariver.engine.api.bridge.model.ApiContext"), classLoader.loadClass("com.alibaba.ariver.engine.api.bridge.extension" + ".BridgeCallback"), new XC_MethodHook() {

                @SuppressLint("WakelockTimeout")
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    Object[] args = param.args;
                    Object object = args[15];
                    Object[] recordArray = new Object[4];
                    recordArray[0] = System.currentTimeMillis();
                    recordArray[1] = args[0];
                    recordArray[2] = args[4];
                    rpcHookMap.put(object, recordArray);
                }

                @SuppressLint("WakelockTimeout")
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    Object object = param.args[15];
                    Object[] recordArray = rpcHookMap.remove(object);
                    if (recordArray != null) {
                        Log.debug("记录\n时间: " + recordArray[0] + "\n方法: " + recordArray[1] + "\n参数: " + recordArray[2] + "\n数据: " + recordArray[3] + "\n");
                    } else {
                        Log.debug("删除记录ID: " + object.hashCode());
                    }
                }

            });
            Log.i(TAG, "hook record request successfully");
        } catch (Throwable t) {
            Log.err(TAG, "hook record request err:", t);
        }
        try {
            rpcResponseUnhook = XHelpers.findAndHookMethod("com.alibaba.ariver.engine.common.bridge.internal.DefaultBridgeCallback", classLoader, "sendJSONResponse", classLoader.loadClass(ClassUtil.JSON_OBJECT_NAME), new XC_MethodHook() {

                @SuppressLint("WakelockTimeout")
                @Override
                protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    Object object = param.thisObject;
                    Object[] recordArray = rpcHookMap.get(object);
                    if (recordArray != null) {
                        recordArray[3] = String.valueOf(param.args[0]);
                    }
                }

            });
            Log.i(TAG, "hook record response successfully");
        } catch (Throwable t) {
            Log.err(TAG, "hook record response err:", t);
        }
    }

    /** 卸载抓包钩子；未安装时是空操作 */
    private static synchronized void uninstallRpcRecordHook() {
        if (rpcResponseUnhook != null) {
            try {
                rpcResponseUnhook.unhook();
            } catch (Throwable e) {
                Log.printStackTrace(e);
            }
            rpcResponseUnhook = null;
        }
        if (rpcRequestUnhook != null) {
            try {
                rpcRequestUnhook.unhook();
            } catch (Throwable e) {
                Log.printStackTrace(e);
            }
            rpcRequestUnhook = null;
        }
        // 卸载后 map 里的残留 entry 会继续强引用 BridgeCallback / 请求体 / 响应体，
        // 而此后已无人 remove，必须在这里清空
        if (!rpcHookMap.isEmpty()) {
            rpcHookMap.clear();
        }
    }

    /** 「抓包记录」开关: 决定是否把 MTOP 请求/响应明文写进抓包记录(capture 本身不受此门控)。 */
    private static boolean dumpEnabled() {
        try {
            return Boolean.TRUE.equals(AppConfig.INSTANCE.getEnableDebugLog());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 主动加载判定：不挂 hook，只看 MtopBuilder/Mtop 是否已可由该 ClassLoader 加载。
     * 成功则可直接 hook，跳过 ClassLoader.loadClass 这个全进程最热方法的监听
     * （FPA/LSPatch 的 Vector 引擎下挂 loadClass hook 会把支付宝启动拖死：黑屏 + 进程被 SIGKILL）。
     */
    private static boolean tryLocateMtopBuilder(ClassLoader cl) {
        if (cl == null) {
            return false;
        }
        boolean located = false;
        try {
            located = Class.forName("mtopsdk.mtop.intf.MtopBuilder", false, cl) != null;
        } catch (Throwable ignored) {
        }
        if (!located) {
            try {
                located = Class.forName("mtopsdk.mtop.intf.Mtop", false, cl) != null;
            } catch (Throwable ignored) {
            }
        }
        mtopBuilderLocated = located;
        return located;
    }

    /**
     * 安装 MTOP 抓包 hook: hook mtopsdk MtopBuilder 的全部 syncRequest/asyncRequest 重载,
     * 顺势捕获宿主 Mtop 实例/ttid/请求头(含 wua、asac), 供芝麻狗/体育乐游记等主动发 MTOP 的模块复用。
     * <p>capture 始终执行(功能必需, 不受调试开关影响); 仅请求/响应明文 dump 用「抓包记录」门控避免刷屏。
     * 幂等; mtopsdk 启动早期未加载时自动重试(每 4s, 最多 5 次)。
     */
    static void installMtopDumpHooks(final ClassLoader cl) {
        if (mtopDumpHooksInstalled || cl == null || Boolean.TRUE.equals(mtopHookGuard.get())) {
            return;
        }
        // 先用宿主 ClassLoader 主动加载 MtopBuilder：成功说明类已可加载，不必挂 ClassLoader.loadClass
        // 这个全进程最热方法的 hook（FPA/LSPatch 下挂上去会拖慢启动，甚至黑屏 / 进程被 SIGKILL）。
        // 主动加载拿不到时也不急着挂 loadClass：先靠 4s 重试反复主动加载（宿主起来后类往往已可加载），
        // 重试耗尽仍拿不到才挂 loadClass 监听兜底（见 scheduleMtopRetry），把 hot hook 尽量移出启动窗口。
        tryLocateMtopBuilder(cl);
        mtopHookGuard.set(Boolean.TRUE);
        try {
            Class<?> mtopBuilderClazz = XHelpers.findClassIfExists("mtopsdk.mtop.intf.MtopBuilder", cl);
            if (mtopBuilderClazz == null) {
                Log.i(TAG, "mtopsdk.mtop.intf.MtopBuilder not ready, retry later");
                scheduleMtopRetry(cl);
                return;
            }
            int overloads = hookAllMtopSendMethods(mtopBuilderClazz);
            // 兜底: 无论发送方法是否挂上都 hook 静态 Mtop.build; 部分宿主只走 build 不发 sync/async
            hookMtopBuild(cl);
            mtopDumpHooksInstalled = true;
            Log.debug(TAG + ", install mtop dump hooks successfully, sendOverloads=" + overloads);
        } catch (Throwable t) {
            Log.err(TAG, "install mtop dump hooks err:", t);
        } finally {
            mtopHookGuard.remove();
        }
    }

    /**
     * 监听 ClassLoader 加载 mtopsdk.mtop.intf.MtopBuilder / Mtop: 支付宝的 mtopsdk 可能由插件
     * ClassLoader 加载、且加载时机晚于模块初始化, 仅靠启动时轮询会漏装(表现为「模板builder=无」
     * → 拿到未初始化 MtopContext 的回退实例 → MTOPCONTEXT_INIT_ERROR)。这里在类真正加载的瞬间
     * 用该类的 ClassLoader 补装捕获 hook, 保证任何时机/任何加载器都能抓到宿主 builder。
     */
    private static void installMtopLoaderHook() {
        if (mtopLoaderHookInstalled) {
            return;
        }
        mtopLoaderHookInstalled = true;
        try {
            XHelpers.findAndHookMethod(ClassLoader.class, "loadClass", String.class, boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            onMtopClassLoaded(param);
                        }
                    });
            try {
                // 部分宿主/插件用单参 loadClass
                XHelpers.findAndHookMethod(ClassLoader.class, "loadClass", String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                onMtopClassLoaded(param);
                            }
                        });
            } catch (Throwable ignored) {
            }
            try {
                Class<?> baseDex = Class.forName("dalvik.system.BaseDexClassLoader");
                XHelpers.findAndHookMethod(baseDex, "findClass", String.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        onMtopClassLoaded(param);
                    }
                });
            } catch (Throwable ignored) {
            }
            Log.i(TAG, "mtop loader hook installed");
        } catch (Throwable t) {
            Log.err(TAG, "install mtop loader hook err:", t);
        }
    }

    private static void onMtopClassLoaded(XC_MethodHook.MethodHookParam param) {
        try {
            Object name = param.args != null && param.args.length > 0 ? param.args[0] : null;
            if (!(name instanceof String)) {
                return;
            }
            String cn = (String) name;
            if (!cn.equals("mtopsdk.mtop.intf.MtopBuilder") && !cn.equals("mtopsdk.mtop.intf.Mtop")) {
                return;
            }
            Object result = param.getResult();
            if (result instanceof Class) {
                installMtopDumpHooks(((Class<?>) result).getClassLoader());
            }
        } catch (Throwable ignored) {
        }
    }

    /** MtopBuilder 延迟重试: 启动早期 mtopsdk 可能尚未加载, 每 4s 重试一次, 最多 5 次。 */
    private static void scheduleMtopRetry(final ClassLoader cl) {
        if (mtopRetryCount.getAndIncrement() >= 5) {
            // 主动加载多次仍拿不到：退而挂 ClassLoader.loadClass 监听兜底。此时启动热路径已过，
            // 挂 hot hook 不再影响首屏（FPA/LSPatch 启动黑屏 / SIGKILL 的风险窗口已关闭）。
            installMtopLoaderHook();
            return;
        }
        try {
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    installMtopDumpHooks(cl);
                }
            }, 4000L);
        } catch (Throwable t) {
            Log.err(TAG, "schedule mtop retry err:", t);
        }
    }

    /** MtopBuilder 上名为 syncRequest/asyncRequest(含各类重载/变体) 的全部方法逐一挂 hook。 */
    private static int hookAllMtopSendMethods(Class<?> clazz) {
        int hooked = 0;
        try {
            // 构造器兜底: 有些宿主只 new MtopBuilder 不走 syncRequest/asyncRequest 的 hook,
            // 在构造时就能捕获(模板 builder / ttid / 请求头)
            for (java.lang.reflect.Constructor<?> ctor : clazz.getDeclaredConstructors()) {
                try {
                    ctor.setAccessible(true);
                    XHelpers.hookMember(ctor, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                            MtopSender.captureBuilder(param.thisObject, param.args);
                        }
                    });
                    hooked++;
                } catch (Throwable t) {
                    Log.i(TAG, "hook MtopBuilder ctor err: " + t);
                }
            }
            for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
                String n = m.getName();
                if (!n.equals("syncRequest") && !n.equals("asyncRequest")
                        && !n.startsWith("syncRequest") && !n.startsWith("asyncRequest")) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                    XHelpers.hookMember(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                            // 顺势捕获宿主 Mtop 实例/ttid/请求头(含 wua、asac), 供芝麻狗等主动发 MTOP 的模块复用
                            MtopSender.captureBuilder(param.thisObject, param.args);
                            if (dumpEnabled()) {
                                logMtopRequestDump(param.thisObject, "MTOP");
                                logMtopResponseDump(param);
                            }
                        }
                    });
                    hooked++;
                } catch (Throwable t) {
                    Log.i(TAG, "hook overload " + n + " err: " + t);
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "enumerate MtopBuilder methods err:", t);
        }
        return hooked;
    }

    /** 兜底: hook 静态 Mtop.build(MtopBuilder), 保证任何版本/任何发送路径都能捕获请求。 */
    private static void hookMtopBuild(ClassLoader cl) {
        try {
            Class<?> mtopClazz = XHelpers.findClassIfExists("mtopsdk.mtop.intf.Mtop", cl);
            if (mtopClazz == null) {
                return;
            }
            int hooked = 0;
            for (java.lang.reflect.Method m : mtopClazz.getDeclaredMethods()) {
                if (!m.getName().equals("build") || !java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                    XHelpers.hookMember(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            // 仅对真正的 MtopBuilder 参数 dump, 避免 Mtop.build 内部半成品请求刷出空 REQ
                            if (param.args != null && param.args.length > 0 && param.args[0] != null
                                    && isMtopBuilderClassName(param.args[0].getClass().getName())) {
                                MtopSender.captureBuilder(param.args[0], param.args);
                                if (dumpEnabled()) {
                                    logMtopRequestDump(param.args[0], "MTOP");
                                }
                            }
                        }
                    });
                    hooked++;
                } catch (Throwable t) {
                    Log.i(TAG, "hook Mtop.build err: " + t);
                }
            }
            Log.i(TAG, "hook Mtop.build fallback overloads=" + hooked);
        } catch (Throwable t) {
            Log.err(TAG, "locate Mtop.build err:", t);
        }
    }

    /** 判定类名是否为宿主 MtopBuilder(含子类/不同包前缀), 放宽捕获范围兼容各版本。 */
    private static boolean isMtopBuilderClassName(String cn) {
        return cn != null && (cn.equals("mtopsdk.mtop.intf.MtopBuilder")
                || cn.startsWith("mtopsdk.mtop.intf.MtopBuilder") || cn.contains("MtopBuilder"));
    }

    /** 打印 MTOP 请求的 api/版本/环境字段/完整 dataText(对照外部抓包软件可视化信息)。 */
    private static void logMtopRequestDump(Object builder, String tag) {
        if (builder == null) {
            return;
        }
        // 同一 builder 短时间窗口内只打印一次, 防止 Mtop.build 兜底与 sync/async 双通道重复刷屏
        long now = System.currentTimeMillis();
        Long last = mtopDumpRecent.get(builder);
        if (last != null && (now - last) < MTOP_DUMP_DEDUP_MS) {
            return;
        }
        mtopDumpRecent.put(builder, now);
        try {
            Object req = getMtopRequest(builder);
            String api = "", ver = "", data = "";
            if (req != null) {
                api = tryGetStr(req, "getApiName");
                ver = tryGetStr(req, "getVersion");
                data = tryGetStr(req, "getData", "getDataText");
            }
            if (data.length() == 0) {
                data = tryGetStr(builder, "getData");
            }
            String host = tryGetStr(builder, "getCustomHost", "getCustomDomain");
            String wua = tryGetStr(builder, "getNeedWua");
            String ttid = tryGetStr(builder, "getTtid");
            // getter 反射失败(宿主版本字段/方法改名)时, 退化为字段级反射: 直接从 req/builder 的字段里捞 api/data
            String extra = "";
            if (api.length() == 0 && data.length() == 0) {
                if (req != null) {
                    extra = dumpObjectFields(req);
                }
                if (extra.isEmpty()) {
                    extra = dumpObjectFields(builder);
                }
                if (api.length() == 0) {
                    api = pickField(extra, "apiName", "api");
                }
                if (data.length() == 0) {
                    data = pickField(extra, "data", "reqData", "requestData", "req");
                }
            }
            StringBuilder sb = new StringBuilder("\n[" + tag + " REQ]");
            if (api.length() > 0) {
                sb.append(" api=").append(api);
            }
            if (ver.length() > 0) {
                sb.append(" v=").append(ver);
            }
            sb.append(" host=").append(host)
                    .append(" wua=").append(wua)
                    .append(" ttid=").append(ttid);
            sb.append("\n").append(data);
            if (extra.length() > 0) {
                sb.append("\n").append(extra);
            }
            // 组装后仍是纯空壳(任何字段都没有) -> 跳过, 避免空 REQ 刷屏
            if (api.length() == 0 && ver.length() == 0 && data.length() == 0
                    && host.length() == 0 && wua.length() == 0 && ttid.length() == 0) {
                return;
            }
            Log.debug(sb.toString());
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    /** 反射枚举对象全部字段(含父类、私有), 拼接 " 字段名=值"; 单字段过长或不可读时安全跳过。 */
    private static String dumpObjectFields(Object obj) {
        if (obj == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(256);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    try {
                        if (seen.contains(f.getName())) {
                            continue;
                        }
                        seen.add(f.getName());
                        f.setAccessible(true);
                        Object v = f.get(obj);
                        if (v == null) {
                            continue;
                        }
                        String s = String.valueOf(v);
                        if (s.length() == 0 || s.length() > 2000) {
                            continue;
                        }
                        if (sb.length() + s.length() > 8000) {
                            break;
                        }
                        sb.append(' ').append(f.getName()).append('=').append(s);
                    } catch (Throwable ignore) {
                    }
                }
            } catch (Throwable ignore) {
            }
            c = c.getSuperclass();
        }
        return sb.toString();
    }

    /** 从 dumpObjectFields 的输出里捞指定语义字段的值(按候选字段名), 用于 getter 失效时兜底。 */
    private static String pickField(String dump, String... fieldNames) {
        if (dump == null || dump.isEmpty()) {
            return "";
        }
        for (String fn : fieldNames) {
            int idx = dump.indexOf(' ' + fn + '=');
            if (idx < 0) {
                continue;
            }
            int start = idx + fn.length() + 2;
            int end = dump.indexOf(' ', start);
            if (end < 0) {
                end = dump.length();
            }
            String v = dump.substring(start, end).trim();
            if (v.length() > 0) {
                return v;
            }
        }
        return "";
    }

    /** 判断类上是否存在无参同名方法, 用于反射前安全校验。 */
    private static boolean hasNoArgMethod(Class<?> clazz, String name) {
        if (clazz == null) {
            return false;
        }
        Class<?> c = clazz;
        while (c != null && c != Object.class) {
            try {
                for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                    if (name.equals(m.getName()) && m.getParameterTypes().length == 0) {
                        return true;
                    }
                }
            } catch (Throwable ignore) {
            }
            c = c.getSuperclass();
        }
        return false;
    }

    /** 打印 MTOP 同步响应。asyncRequest 的返回值是 mtopsdk.mtop.common.ApiID(仅是请求句柄, 无 getRetCode),
     *  非响应对象直接跳过, 避免每次异步请求都反射失败刷 ERROR 栈。 */
    private static void logMtopResponseDump(XC_MethodHook.MethodHookParam param) {
        try {
            Object resp = param.getResult();
            if (resp == null || !hasNoArgMethod(resp.getClass(), "getRetCode")) {
                return;
            }
            StringBuilder sb = new StringBuilder("\n[MTOP RESP]");
            sb.append(" retCode=").append(safeStr(XHelpers.callMethod(resp, "getRetCode")));
            sb.append(" retMsg=").append(safeStr(XHelpers.callMethod(resp, "getRetMsg")));
            try {
                Object djson = XHelpers.callMethod(resp, "getDataJsonObject");
                sb.append("\n").append(safeStr(djson));
            } catch (Throwable ignore) {
            }
            Log.debug(sb.toString());
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    /** 依次调用多个候选 getter, 返回第一个非空值的字符串形式; 全部失败返回空串。 */
    private static String tryGetStr(Object obj, String... getterNames) {
        if (obj == null) {
            return "";
        }
        for (String gn : getterNames) {
            try {
                Object v = XHelpers.callMethod(obj, gn);
                if (v != null) {
                    return safeStr(v);
                }
            } catch (Throwable ignore) {
            }
        }
        return "";
    }

    /** 取 MtopBuilder 的 MtopRequest: 优先 getRequest(), 失败则按字段类型名反射查找。 */
    private static Object getMtopRequest(Object builder) {
        if (builder == null) {
            return null;
        }
        try {
            Object r = XHelpers.callMethod(builder, "getRequest");
            if (r != null) {
                return r;
            }
        } catch (Throwable ignore) {
        }
        try {
            for (java.lang.reflect.Field f : builder.getClass().getDeclaredFields()) {
                if (f.getType().getName().contains("MtopRequest")) {
                    f.setAccessible(true);
                    Object r = f.get(builder);
                    if (r != null) {
                        return r;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static String safeStr(Object o) {
        if (o == null) {
            return "";
        }
        try {
            return String.valueOf(o);
        } catch (Throwable t) {
            return "";
        }
    }

    private synchronized static void destroyHandler(Boolean force) {
        try {
            if (force) {
                if (service != null) {
                    stopHandler();
                    BaseModel.destroyData();
                    Status.unload();
                    NotificationUtil.stop();
                    RpcIntervalLimit.clearIntervalLimit();
                    ConfigV2.unload();
                    Model.destroyAllModel();
                    UserIdMap.unload();
                }
                uninstallRpcRecordHook();
                // 复位 MTOP dump 安装标记, 下次 initHandler 允许重新安装(mtopsdk 重载后类可能变化)
                mtopDumpHooksInstalled = false;
                mtopRetryCount.set(0);
                if (wakeLock != null) {
                    wakeLock.release();
                    wakeLock = null;
                }
                releaseWifiLock();
                if (rpcBridge != null) {
                    rpcVersion = null;
                    rpcBridge.unload();
                    rpcBridge = null;
                }
            } else {
                ModelTask.stopAllTask();
            }
        } catch (Throwable th) {
            Log.err(TAG, "stopHandler err:", th);
        }
    }

    /**
     * 申请 WiFi 锁：让 WiFi 射频在唤醒执行窗口内保持连接。
     * <p>只在<b>唤醒执行窗口</b>内持有，跑完立刻释放：常驻会让 WiFi 永远进不了省电模式，反而更耗电。
     * <p>锁模式用 {@code WIFI_MODE_FULL}（不指定 HIGH_PERF）：后者会强制高性能、
     * 阻止驱动进入省电功耗模式，对只在半夜跑几分钟的场景没必要。
     * <p>Android 10+ 需要 {@code ACCESS_WIFI_STATE} 才能拿 WifiManager 的服务，宿主（支付宝）本身有这些权限；
     * 取不到就放弃，不影响其它功能。
     */
    @SuppressLint("WakelockTimeout")
    private static synchronized void acquireWifiLock() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                return;
            }
            // 设置里关掉「定时唤醒时保持 WiFi 连接」就不申请
            if (!Boolean.TRUE.equals(AppConfig.INSTANCE.getKeepWifiOnWake())) {
                return;
            }
            Context ctx = context != null ? context : service;
            if (ctx == null) {
                return;
            }
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm == null) {
                return;
            }
            wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL, "Sesame:WifiKeepAlive");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
            wifiLockWarned = false;
        } catch (Throwable t) {
            if (!wifiLockWarned) {
                wifiLockWarned = true;
                Log.record("WiFi 锁申请失败#深睡唤醒时可能等不到网络就绪");
                Log.printStackTrace(TAG, t);
            }
        }
    }

    /** 释放 WiFi 锁（重载时调用，避免旧锁泄漏），同时撤销旧的延时释放任务。 */
    private static synchronized void releaseWifiLock() {
        Handler handler = mainHandler;
        if (handler != null) {
            handler.removeCallbacks(WIFI_LOCK_RELEASE);
        }
        try {
            if (wifiLock != null) {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
                wifiLock = null;
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    private static final Runnable WIFI_LOCK_RELEASE = ApplicationHook::releaseWifiLockIfIdle;

    /** 到点时仍有模块运行就续期；只在任务结束后的空闲窗口真正释放。 */
    private static synchronized void releaseWifiLockIfIdle() {
        if (ModelTask.isAnyTaskRunning()) {
            releaseWifiLockLater(WAKEUP_WIFI_LOCK_HOLD_MS);
            return;
        }
        releaseWifiLock();
    }

    /**
     * 延时释放 WiFi 锁：到点仍有任务则续期，全部结束后才释放。
     * <p>所有调用共用一个 Runnable，重新排期会撤销旧释放任务，避免旧定时器误放新申请的锁。
     */
    private static void releaseWifiLockLater(long holdMillis) {
        try {
            Handler handler = mainHandler;
            if (handler == null) {
                releaseWifiLock();
                return;
            }
            handler.removeCallbacks(WIFI_LOCK_RELEASE);
            handler.postDelayed(WIFI_LOCK_RELEASE, holdMillis);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            releaseWifiLock();
        }
    }

    /**
     * 网络不可用时的处理：拉住 WiFi、等网络就绪、再排下一跳。
     * <p><b>不拉起登录页</b>：登录态是好的，只是网络暂时不通；
     * 拉登录页会触发用户的「连接失败，请确认网络设置」弹窗，且登录页 onResume
     * 会重新起跑 → 探活再失败 → 再次拉登录页，形成死循环。
     * <p>WiFi 锁只在这段等待窗口内持有，等完即放，避免 WiFi 长期进不了省电模式。
     * <p><b>短间隔重试</b>：网络恢复可能就在几分钟之后，若按完整检查间隔排下一跳，
     * 半夜这一轮就白丢了（日志里出现过 05:57 失败、下一轮 07:18 才来）。
     * 故前 {@link #NETWORK_UNAVAILABLE_MAX_RETRY} 次用 3 分钟重试，用完上限再退回常规间隔。
     */
    private static void handleNetworkUnavailable() {
        try {
            acquireWifiLock();
            /*
             * 探活报了「网络不可用」就亮屏，不看系统判据：
             * 系统可能认为网络「已就绪」（WiFi 已连、VALIDATED）但实际链路是死的
             * （支付宝仍回 error 48/13）——这种「假就绪」进不了 awaitNetworkBeforeExec
             * 的亮屏分支，夜间就永远不亮屏。亮屏打断深度休眠，链路常能随之重建。
             * 45 秒内的重复调用由 wakeScreen 自己跳过，不会叠加唤醒锁。
             */
            if (Boolean.TRUE.equals(AppConfig.INSTANCE.getWakeScreenOnNetworkFail())) {
                NetworkUtil.wakeScreen(WAKEUP_NETWORK_WAIT_MS);
            }
            // 等网络就绪（最长 30 秒）；内部已含唤醒网络与亮屏，等不到也照常排下一跳
            boolean networkReady = awaitNetworkBeforeExec(WAKEUP_NETWORK_WAIT_MS);
            releaseWifiLockLater(WAKEUP_WIFI_LOCK_HOLD_MS);
            /*
             * 网络请求要持有到本轮重试结束，不能在这里撤：
             * 刚拉起来的链路在 requestNetwork 撤掉后可能立刻掉回省电，
             * 3 分钟后重试时又得从头唤醒一次。
             * 撤掉的时机放在探活成功之后（见 probeLoginState）。
             */
            if (networkReady && networkReadyRetryCount < NETWORK_READY_MAX_RETRY) {
                /*
                 * 链路已经被拉通（亮屏/唤醒生效）：再干等 3 分钟毫无意义，
                 * 短间隔重试即可。用独立计数且限次，避免探活一直失败时变成短间隔死循环。
                 */
                networkReadyRetryCount++;
                Log.record("网络已拉通#" + (NETWORK_READY_RETRY_MILLIS / 1000L) + " 秒后重试（第 "
                        + networkReadyRetryCount + " 次）");
                execDelayedHandler(NETWORK_READY_RETRY_MILLIS);
                return;
            }
            if (networkUnavailableRetryCount < NETWORK_UNAVAILABLE_MAX_RETRY) {
                networkUnavailableRetryCount++;
                Log.record("网络不可用#" + (NETWORK_UNAVAILABLE_RETRY_MILLIS / 60_000L) + " 分钟后重试（第 "
                        + networkUnavailableRetryCount + " 次）");
                execDelayedHandler(NETWORK_UNAVAILABLE_RETRY_MILLIS);
            } else {
                // 重试次数用尽：网络可能长时间不通，退回常规间隔，避免空转耗电
                Log.record("网络不可用重试已达上限#退回常规检查间隔");
                networkUnavailableRetryCount = 0;
                execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), FALLBACK_INTERVAL));
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /**
     * 跑一次探活，超时返回 null。
     * <p>超时后必须 cancel：否则这条线程仍在发 RPC，下一轮 check 又起一条 ——
     * 每轮泄漏一条，长时间运行会把宿主的连接数打满。
     *
     * @param checkStartTimestamp 本轮探活起点，用于把耗时补齐到 CHECK_TIMEOUT_MS
     * @return 探活结果；null=超时（网络或宿主无响应，无法判断登录态）
     */
    private static AntMemberRpcCall.CheckResult runCheckOnce(long checkStartTimestamp)
            throws InterruptedException, ExecutionException {
        FutureTask<AntMemberRpcCall.CheckResult> checkTask = new FutureTask<>(AntMemberRpcCall::check);
        Thread checkThread = new Thread(checkTask);
        checkThread.start();
        try {
            return checkTask.get(CHECK_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            checkTask.cancel(true);
            checkThread.interrupt();
            long elapsed = System.currentTimeMillis() - checkStartTimestamp;
            long waitTime = CHECK_TIMEOUT_MS - elapsed;
            if (waitTime > 0) {
                Thread.sleep(waitTime);
            }
            Log.record("执行失败：检查超时#网络或宿主无响应，耗时" + elapsed + "ms");
            return null;
        }
    }

    /**
     * 探活；首次结果不明确（超时 / 拿不到响应）时，先拉住 WiFi 等网络就绪，再探一次。
     * <p><b>为什么必须二次确认</b>：拉登录页是破坏性动作 —— 网络不通时登录页自己发请求同样失败，
     * 宿主弹「连接失败，请确认网络设置」，登录页 onResume 又会重新起跑 → 死循环。
     * 而探活失败有三种形态都可能只是网络问题：桥接层没拿到响应（响应为空）、
     * 请求挂在 WiFi 重连的空档上（超时）、框架层直接拒收（code:13）。
     * 只有网络确认可用、探活仍失败，才说明登录态真的失效。
     *
     * @return OK=登录态正常；NETWORK_UNAVAILABLE=网络不通，别动登录态；NEEDS_LOGIN=网络已就绪仍失败
     */
    private static AntMemberRpcCall.CheckResult probeLoginState(long checkStartTimestamp)
            throws InterruptedException, ExecutionException {
        AntMemberRpcCall.CheckResult result = runCheckOnce(checkStartTimestamp);
        if (result == AntMemberRpcCall.CheckResult.OK
                || result == AntMemberRpcCall.CheckResult.NETWORK_UNAVAILABLE) {
            // 探活已有明确结论：网络请求不必再持有，撤掉避免长期占用系统资源
            if (result == AntMemberRpcCall.CheckResult.OK) {
                NetworkUtil.releaseWakeRequest();
            }
            return result;
        }
        // 超时（null）与 NEEDS_LOGIN 都排除不了「只是网络暂时不通」，先确认网络再定性
        Log.record("首次探活未通过#" + (result == null ? "超时" : result) + "，先确认网络再重试");
        acquireWifiLock();
        boolean networkReady = awaitNetworkBeforeExec(WAKEUP_NETWORK_WAIT_MS);
        /*
         * 判「网络未就绪」不能直接放弃：锁屏深睡时 getActiveNetwork() 会被系统摘掉，
         * 判据说没网但进程实际能发包（出现过判未就绪却拿到完整网关响应的情况）。
         * 故这里一律再探一次，让真实链路说话；探不通才按网络不可用处理。
         */
        if (!networkReady) {
            Log.record("网络判未就绪#仍再探一次（锁屏下判据可能失真）");
        }
        AntMemberRpcCall.CheckResult retry = runCheckOnce(System.currentTimeMillis());
        if (retry == null) {
            if (!networkReady) {
                // 等不到网络、探活也拿不到响应：按网络不通处理，不动登录态
                Log.record("探活失败且网络未就绪#不重登，等网络恢复后重试");
                return AntMemberRpcCall.CheckResult.NETWORK_UNAVAILABLE;
            }
            // 网络已确认可用仍拿不到响应：按登录态失效处理，交给 reLogin 兜底
            Log.record("网络已就绪但探活仍超时#按登录态失效处理");
            return AntMemberRpcCall.CheckResult.NEEDS_LOGIN;
        }
        Log.record("探活重试结果#" + retry);
        if (retry == AntMemberRpcCall.CheckResult.OK) {
            // 链路已通：撤掉主动请求，别一直占着系统资源
            NetworkUtil.releaseWakeRequest();
        }
        return retry;
    }

    /**
     * 深睡唤醒后的网络等待。
     * <p>闹钟只唤醒 CPU，WiFi 射频此时可能还在休眠或重连中，
     * 立刻发 RPC 会打在空档上，宿主弹「连接失败，请确认网络设置」。
     * 这里先等网络就绪再跑任务；等不到也照常跑（不能因为没网就整轮不跑）。
     *
     * @param timeoutMillis 最长等待毫秒数
     * @return true=已就绪；false=超时仍未就绪
     */
    private static boolean awaitNetworkBeforeExec(long timeoutMillis) {
        try {
            if (NetworkUtil.isNetworkReady()) {
                return true;
            }
            /*
             * 判未就绪时先把无线电叫起来：夜间深睡 WiFi/移动数据都被省电策略关掉，
             * 干等 30 秒等不回来，必须主动让系统去建立连接。
             */
            NetworkUtil.wakeNetwork();
            /*
             * 亮屏打断深度休眠：实测 requestNetwork 在深睡下拉不回网络（活动网络一直为无），
             * 亮屏后约 1.6 秒系统就分配了可用网络 —— 这是夜间唯一真正有效的手段。
             * 放在这里而不是只在网络不可用收尾处：首次探活超时也走本方法，
             * 提前亮屏能省掉「白等 30 秒 + 再探 20 秒」那 50 秒。
             */
            if (Boolean.TRUE.equals(AppConfig.INSTANCE.getWakeScreenOnNetworkFail())) {
                NetworkUtil.wakeScreen(timeoutMillis);
            }
            /*
             * 把「为什么判未就绪」一次打全：设备在 Doze 是整夜的常态（误报过一次，
             * 刷了一整晚「请加白名单」），真正要看的是白名单有没有生效、
             * 活动网络被系统摘掉没有、缺哪些能力。再加一次真实建连，
             * 直接回答「到底是不通，还是只是慢」。
             */
            Log.record("网络诊断#" + NetworkUtil.describeNetworkState()
                    + " " + NetworkUtil.pingGateway());
            if (NetworkUtil.isDeviceIdle() && !NetworkUtil.isIgnoringBatteryOptimizations()) {
                Log.record("设备处于深度休眠(Doze)且支付宝未被豁免#系统会暂停应用网络访问，请把支付宝加入电池优化白名单");
            }
            long start = System.currentTimeMillis();
            Log.record("等待网络就绪#深睡后 WiFi 可能仍在重连");
            boolean ready = NetworkUtil.awaitNetworkReady(timeoutMillis);
            long cost = System.currentTimeMillis() - start;
            if (ready) {
                Log.record("网络已就绪#等待" + cost + "ms");
            } else {
                Log.record("网络等待超时#" + cost + "ms，仍继续执行；再测一次建连："
                        + NetworkUtil.pingGateway());
            }
            return ready;
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return false;
        }
    }

    private static void execHandler() {
        try {
            NotificationUtil.setRunning();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        startMainTask();
    }

    /**
     * 轮次等待期间刷新一次通知正文。
     * <p>轮次等待中这一轮不跑任务，没人调用 trackTaskStart/trackTaskEnd，
     * updateLastExecText 也就不会被触发，通知正文会停在「启动中」。
     * 这里补写「等待执行 + 下次执行」，下次执行用轮次到期时刻（resumeAt）。
     * <p>不在轮次等待中时什么都不做：正常路径由模块任务收尾写「等待执行」。
     */
    private static void refreshRoundWaitingNotice() {
        try {
            if (!AccountSwitchController.isRoundWaiting()) {
                return;
            }
            NotificationUtil.updateIdleText(AccountSwitchController.getRoundResumeAt());
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    /**
     * 改了「切换账号定时执行」之后刷新状态栏的「下次执行」。
     * <p>多账号设置页的改动是「即时写盘」，不走重载流程 —— 宿主进程完全不知情，
     * 通知正文会一直停在旧的「下次执行」时刻，要等下一次任务跑完才更新。
     * <p>这里只重算显示内容：不触发任务、不重排期、不动任何轮次状态。
     */
    private static void refreshNoticeForScheduleChange() {
        try {
            // 读配置要走盘（readFresh），不能占用广播接收的主线程
            new Thread(() -> {
                try {
                    NotificationUtil.refreshNextExecTime();
                } catch (Exception e) {
                    Log.printStackTrace(e);
                }
            }, "Sesame-RefreshNotice").start();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    /** 起跳失败或取不到间隔时的兜底排期间隔（下限 1 分钟，避免自旋） */
    private static final long FALLBACK_INTERVAL = 60_000;

    /** 探活判网络不可用后的重试间隔：3 分钟（网络恢复通常就在几分钟内） */
    private static final long NETWORK_UNAVAILABLE_RETRY_MILLIS = 3 * 60_000L;

    /** 探活判网络不可用后的最大连续重试次数；用尽后退回常规检查间隔，避免整夜空转 */
    private static final int NETWORK_UNAVAILABLE_MAX_RETRY = 5;

    /** 探活判网络不可用的连续重试计数；探活成功后清零 */
    private static volatile int networkUnavailableRetryCount = 0;

    /**
     * 网络已被拉通（亮屏/唤醒生效）后的重试间隔：15 秒。
     * <p>链路已通就不必再按 3 分钟干等；实测亮屏后 1.6 秒就能拿到可用网络。
     */
    private static final long NETWORK_READY_RETRY_MILLIS = 15_000L;

    /**
     * 网络已拉通时的短间隔重试上限；用尽后退回网络不可用的常规重试，避免短间隔死循环。
     */
    private static final int NETWORK_READY_MAX_RETRY = 3;

    /** 网络已拉通时的短间隔重试计数；探活成功后清零 */
    private static volatile int networkReadyRetryCount = 0;

    /**
     * 深睡唤醒后等待网络就绪的最长时间（毫秒）。
     * <p>WiFi 从休眠到重连通常几秒，给 30 秒足够；超时也照常跑，不因没网就整轮不跑。
     */
    private static final long WAKEUP_NETWORK_WAIT_MS = 30_000L;

    /** WiFi 锁的空闲释放延迟；到点仍有模块运行会自动续期，不再把长轮次截断在 10 分钟。 */
    private static final long WAKEUP_WIFI_LOCK_HOLD_MS = 10 * 60_000L;

    /**
     * 单轮 check 的超时窗口：既是 FutureTask.get 的上限，也是失败后补齐到整轮网格的基准。
     * <p>20 秒而非 10 秒：夜间链路只是慢，响应常常在 10 秒超时后几十毫秒才到
     * （日志里 00:19:02.073 超时、00:19:02.105 才收到网关响应）。
     * 卡在 10 秒会让每一轮都白等 30 秒再探第二次。
     */
    private static final long CHECK_TIMEOUT_MS = 20_000;

    /** 重载/切号时等待旧任务线程真正退出的超时 */
    private static final long TASK_STOP_WAIT_MILLIS = 30_000L;

    /** 起跳的公共实现：线程起不来等异常不能逃到宿主主线程（执行槽已由 BaseTask 归还） */
    private static void startMainTask() {
        startMainTaskWithRetry(MAIN_TASK_SLOT_RETRY_TIMES, MAIN_TASK_SLOT_RETRY_INTERVAL);
    }

    /** 主任务执行槽未就绪时的重试次数与间隔（切号后上一代线程退出需要一点时间） */
    private static final int MAIN_TASK_SLOT_RETRY_TIMES = 6;
    private static final long MAIN_TASK_SLOT_RETRY_INTERVAL = 500L;

    /**
     * 起跳并在执行槽被占用时重试。
     * <p>{@code BaseTask.startTask} 抢不到槽就放弃本轮；切号暂停任务后立刻恢复时，
     * 上一代线程可能还没退出，这一轮就白跑了（要等一整个执行间隔才会再来）。
     * <p>重试用尽后走常规兜底续排，保证任务链不断。
     */
    private static void startMainTaskWithRetry(int remainTimes, long intervalMillis) {
        try {
            if (Boolean.TRUE.equals(mainTask.startTask(false)) || tickScheduled) {
                return;
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
        if (remainTimes <= 0) {
            // 重试用尽：按常规间隔续排，别让任务链断掉
            execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), FALLBACK_INTERVAL));
            return;
        }
        Handler handler = mainHandler;
        if (handler == null) {
            execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), FALLBACK_INTERVAL));
            return;
        }
        handler.postDelayed(MAIN_RETRY, intervalMillis);
    }

    /** 是否已有待发的下一跳：单链之下既用它兜底续排，又不覆盖本轮更早的显式排期（定时执行、reLogin 快重试） */
    private static volatile boolean tickScheduled = false;

    /** 待发 tick 的预定触发时刻，仅用于"排期被覆盖"的日志归因 */
    private static volatile long scheduledExecAt = 0;

    /** 延迟触发的一跳：提成常量才能在下一次排期前 removeCallbacks 掉旧链（重载/切号会重建 mainTask） */
    private static final Runnable MAIN_TICK = () -> {
        tickScheduled = false;
        scheduledExecAt = 0;
        try {
            NotificationUtil.setRunning();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        startMainTask();
    };

    /** 起跳重试的具名 Runnable：可被 removeCallbacks 移除。
     * <p>原实现用 lambda 投递，stopHandler() 摘不掉它：
     * 重载后旧链仍会 startMainTask()，与新一轮抢同一个执行槽。
     */
    private static final Runnable MAIN_RETRY = new Runnable() {
        @Override
        public void run() {
            startMainTaskWithRetry(MAIN_TASK_SLOT_RETRY_TIMES - 1, MAIN_TASK_SLOT_RETRY_INTERVAL);
        }
    };

    /** 只收能量窗口内的重收间隔：好友能量 7:00 起陆续成熟，5 分钟一轮足够兜住 */
    private static final long ENERGY_WINDOW_INTERVAL = 5 * 60 * 1000L;

    /**
     * 计算下一轮的排期延迟。平日按执行间隔；「只收能量时间」窗口内压到 5 分钟一轮，
     * 窗口即将开始、下一轮会整段跳过窗口时，提前排到窗口开始后 1 分钟。
     * <p>默认 06:55:30 那轮跑完后要按执行间隔（默认 50 分钟）等到 7:45，
     * 7:00~7:31 陆续成熟的好友能量中间没有任何一次收取机会，
     * 表现就是「早上那波完全不收能量」。
     */
    private static long getNextInterval(long checkInterval) {
        List<String> ranges = BaseModel.getEnergyTime().getValue();
        if (ranges == null || ranges.isEmpty() || checkInterval <= 0) {
            return checkInterval;
        }
        long now = System.currentTimeMillis();
        for (String range : ranges) {
            if (range == null || !range.contains("-")) {
                continue;
            }
            String[] parts = range.trim().split("-");
            if (parts.length != 2) {
                continue;
            }
            Calendar start = TimeUtil.getTodayCalendarByTimeStr(parts[0].trim());
            Calendar end = TimeUtil.getTodayCalendarByTimeStr(parts[1].trim());
            if (start == null || end == null) {
                continue;
            }
            long startMillis = start.getTimeInMillis();
            long endMillis = end.getTimeInMillis();
            if (endMillis <= startMillis) {
                // 跨天窗口（如 2359-0030）：结束时间落在次日
                endMillis += TimeUnit.DAYS.toMillis(1);
            }
            if (now >= startMillis && now < endMillis) {
                return Math.min(checkInterval, ENERGY_WINDOW_INTERVAL);
            }
            if (now < startMillis && startMillis - now < checkInterval) {
                return startMillis - now + 60_000L;
            }
        }
        return checkInterval;
    }

    private static void execDelayedHandler(long delayMillis) {
        // 调度时立即记录下次执行时间，所有任务完成时 updateLastExecText 会一并写入
        try {
            NotificationUtil.setNextExecTime(System.currentTimeMillis() + delayMillis);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        long newExecAt = System.currentTimeMillis() + delayMillis;
        if (tickScheduled) {
            // 后写覆盖前写（如 reLogin 覆盖"定时执行"）会让原排期静默失效，记一行便于归因
            Log.record("排期被覆盖：原定 " + TimeUtil.getTimeStr(scheduledExecAt) + " → 改为 " + TimeUtil.getTimeStr(newExecAt));
        }
        // 先摘掉上一条排期，否则每次重载/切号都会多留一条幽灵链，每个 interval 触发两次
        mainHandler.removeCallbacks(MAIN_TICK);
        mainHandler.postDelayed(MAIN_TICK, delayMillis);
        scheduledExecAt = newExecAt;
        tickScheduled = true;
    }

    private static void stopHandler() {
        mainTask.stopTask();
        ModelTask.stopAllTask();
        // 一并清掉待发 tick：否则重载后新周期第一轮会误判「已排期」而跳过续排，下一跳由上一周期的时刻决定
        mainHandler.removeCallbacks(MAIN_TICK);
        mainHandler.removeCallbacks(MAIN_RETRY);
        mainHandler.removeCallbacks(WIFI_LOCK_RELEASE);
        tickScheduled = false;
        scheduledExecAt = 0;
    }

    /** 黑名单周期重置：正常由 00:00 闹钟触发，初始化与任务 tick 作为漏闹钟补偿。 */
    private static void resetBlacklistsIfDue() {
        try {
            if (!Boolean.TRUE.equals(AppConfig.INSTANCE.getBlacklistResetEnabled())) {
                return;
            }
            Long nextAt = AppConfig.INSTANCE.getBlacklistResetNextAt();
            if (nextAt == null || nextAt <= 0) {
                // 旧配置或手工编辑导致排期缺失时只补排期，不在任意时刻突然清空。
                AppConfig.INSTANCE.scheduleBlacklistResetFromNow();
                AppConfig.save();
                return;
            }
            if (System.currentTimeMillis() < nextAt) {
                return;
            }
            if (ConfigV2.resetAllBlacklists()) {
                AppConfig.INSTANCE.scheduleBlacklistResetFromNow();
                AppConfig.save();
                Log.record("下次黑名单重置时间：" + TimeUtil.getTimeStr(AppConfig.INSTANCE.getBlacklistResetNextAt()));
            }
        } catch (Throwable t) {
            Log.printStackTrace("黑名单重置执行失败", t);
        }
    }

    public static void updateDay() {
        resetBlacklistsIfDue();
        Calendar nowCalendar = Calendar.getInstance();
        try {
            int nowYear = nowCalendar.get(Calendar.YEAR);
            int nowMonth = nowCalendar.get(Calendar.MONTH);
            int nowDay = nowCalendar.get(Calendar.DAY_OF_MONTH);
            if (dayCalendar.get(Calendar.YEAR) != nowYear || dayCalendar.get(Calendar.MONTH) != nowMonth || dayCalendar.get(Calendar.DAY_OF_MONTH) != nowDay) {
                dayCalendar = (Calendar) nowCalendar.clone();
                dayCalendar.set(Calendar.HOUR_OF_DAY, 0);
                dayCalendar.set(Calendar.MINUTE, 0);
                dayCalendar.set(Calendar.SECOND, 0);
                Log.record("日期更新为：" + nowYear + "-" + (nowMonth + 1) + "-" + nowDay);
                setWakenAtTimeAlarm();
            }
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            Statistics.save(nowCalendar);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            Status.save(nowCalendar);
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
        try {
            FriendWatch.updateDay();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    @SuppressLint({"ScheduleExactAlarm", "MissingPermission"})
    private static Boolean setAlarmTask(long triggerAtMillis, PendingIntent operation) {
        try {
            AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                // Android 12+ 未授予「精确闹钟」权限时 setExact 会抛 SecurityException，
                // 导致定时唤醒静默失效（不是不准时，是根本不触发）。回退到不精确闹钟，
                // 保证进程被杀后仍能被拉起，时间可能有漂移但不会整轮丢失。
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation);
            }
            return true;
        } catch (Throwable th) {
            Log.err(TAG, "setAlarmTask err:", th);
        }
        return false;
    }

    private static Boolean unsetAlarmTask(PendingIntent operation) {
        try {
            if (operation != null) {
                AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                alarmManager.cancel(operation);
            }
            return true;
        } catch (Throwable th) {
            Log.err(TAG, "unsetAlarmTask err:", th);
        }
        return false;
    }

    /**
     * 替换 RPC 实现（离线模式、诊断、单元测试注入替身）；传 null 回到默认的支付宝 RPC 桥。
     * <p>注入替身后，RpcCall 构造的请求体（method + data）原样交给替身，
     * 因此不连真机也能检查请求体。
     */
    public static void setRpcBridge(RpcBridge bridge) {
        rpcBridge = bridge;
    }

    /** 运行中途网络恢复互斥：同一断网窗口只恢复一次，冷却回放不会触发连续亮屏。 */
    private static final Object NETWORK_RECOVERY_LOCK = new Object();
    private static final long NETWORK_RECOVERY_MIN_INTERVAL_MS = 60_000L;
    private static boolean networkRecoveryInProgress = false;
    private static long lastNetworkRecoveryAt = 0L;

    /** @return true=网络已确认就绪，可以解除短冷却又重试一次 */
    private static boolean recoverNetworkDuringRun(String method) {
        synchronized (NETWORK_RECOVERY_LOCK) {
            long now = System.currentTimeMillis();
            if (networkRecoveryInProgress || now - lastNetworkRecoveryAt < NETWORK_RECOVERY_MIN_INTERVAL_MS) {
                return false;
            }
            networkRecoveryInProgress = true;
            lastNetworkRecoveryAt = now;
            long recoveryStart = System.currentTimeMillis();
            try {
                Log.record("运行中途网络不可达#主动唤醒网络并等待就绪#method=" + method);
                acquireWifiLock();
                // 系统状态可能误报已就绪，宿主却已返回 error 48，因此不能只在判未就绪时才唤醒。
                NetworkUtil.wakeNetwork();
                if (Boolean.TRUE.equals(AppConfig.INSTANCE.getWakeScreenOnNetworkFail())) {
                    NetworkUtil.wakeScreen(WAKEUP_NETWORK_WAIT_MS);
                }
                if (!awaitNetworkBeforeExec(WAKEUP_NETWORK_WAIT_MS)) {
                    Log.record("网络仍未就绪，放弃本次重试#等待" + (System.currentTimeMillis() - recoveryStart) + "ms#method=" + method);
                    return false;
                }
                io.github.daqinshihuang.sesame.util.ServerGuard.clearNetworkCooldown(method);
                Log.record("网络已恢复，重试请求：" + method + "#耗时" + (System.currentTimeMillis() - recoveryStart) + "ms");
                return true;
            } finally {
                networkRecoveryInProgress = false;
                releaseWifiLockLater(WAKEUP_WIFI_LOCK_HOLD_MS);
            }
        }
    }

    private static String requestStringWithRecovery(String method, String data, String relation,
                                                    int tryCount, int retryInterval) {
        String response = rpcBridge.requestString(method, data, relation, tryCount, retryInterval);
        if (isNetworkUnavailableResponse(response) && recoverNetworkDuringRun(method)) {
            return rpcBridge.requestString(method, data, relation, tryCount, retryInterval);
        }
        return response;
    }

    private static RpcEntity requestObjectWithRecovery(RpcEntity request, int tryCount, int retryInterval) {
        RpcEntity entity = rpcBridge.requestObject(request, tryCount, retryInterval);
        if (entity != null && isNetworkUnavailableResponse(entity.getResponseString())
                && recoverNetworkDuringRun(request.getRequestMethod())) {
            // 使用新实体重试，避免首次失败的 hasError/response 残留污染成功结果。
            return rpcBridge.requestObject(request.getRequestMethod(), request.getRequestData(),
                    request.getRequestRelation(), tryCount, retryInterval);
        }
        return entity;
    }

    /** 响应里是否带「网络不可用」信号（与探活同一套判据） */
    private static boolean isNetworkUnavailableResponse(String response) {
        if (response == null || response.isEmpty()) {
            return false;
        }
        try {
            return io.github.daqinshihuang.sesame.util.MessageUtil.isNetworkUnavailable(
                    new org.json.JSONObject(response));
        } catch (Throwable t) {
            return false;
        }
    }

    public static String requestString(RpcEntity rpcEntity) {
        return requestString(rpcEntity, 3, -1);
    }

    public static String requestString(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        return requestStringWithRecovery(rpcEntity.getRequestMethod(), rpcEntity.getRequestData(),
                rpcEntity.getRequestRelation(), tryCount, retryInterval);
    }

    public static String requestString(String method, String data) {
        return requestString(method, data, null, 3, -1);
    }

    public static String requestString(String method, String data, String relation) {
        return requestString(method, data, relation, 3, -1);
    }

    public static String requestString(String method, String data, int tryCount, int retryInterval) {
        return requestString(method, data, null, tryCount, retryInterval);
    }

    public static String requestString(String method, String data, String relation, int tryCount, int retryInterval) {
        return requestStringWithRecovery(method, data, relation, tryCount, retryInterval);
    }

    public static RpcEntity requestObject(RpcEntity rpcEntity) {
        return requestObject(rpcEntity, 3, -1);
    }

    public static RpcEntity requestObject(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        return requestObjectWithRecovery(rpcEntity, tryCount, retryInterval);
    }

    public static RpcEntity requestObject(String method, String data) {
        return requestObject(new RpcEntity(method, data), 3, -1);
    }

    public static RpcEntity requestObject(String method, String data, String relation) {
        return requestObject(new RpcEntity(method, data, relation), 3, -1);
    }

    public static RpcEntity requestObject(String method, String data, int tryCount, int retryInterval) {
        return requestObject(new RpcEntity(method, data), tryCount, retryInterval);
    }

    public static RpcEntity requestObject(String method, String data, String relation, int tryCount, int retryInterval) {
        return requestObject(new RpcEntity(method, data, relation), tryCount, retryInterval);
    }

    /**
     * 原样发送调用方拼好的信封 JSON，不做任何字段加工（供逐字节复现抓包请求）。
     * <p>当前桥接实现不支持时返回 null，调用方自行回落完整信封。
     */
    public static String requestRawEnvelope(String method, String envelopeJson) {
        String response = rpcBridge.requestRawEnvelope(method, envelopeJson);
        if (isNetworkUnavailableResponse(response) && recoverNetworkDuringRun(method)) {
            return rpcBridge.requestRawEnvelope(method, envelopeJson);
        }
        return response;
    }

    /**
     * 在本进程内重载 hook，效果等同 restart 广播；同进程自救绕广播只会多依赖一次分发，
     * 而服务刚被销毁时那恰恰是最不可靠的一环。
     */
    private void restartSelf(boolean exec) {
        new Thread(() -> {
            try {
                initHandler(true, exec);
            } catch (Throwable th) {
                Log.printStackTrace(TAG, th);
            }
        }, "Sesame-Restart").start();
    }

    /** 定时唤醒的 Intent：action 独立于业务广播，并带上由令牌派生的 nonce */
    private static Intent alarmIntent() {
        Intent intent = new Intent(ACTION_ALARM_EXECUTE);
        // 定向到模块包：闹钟由模块进程的静态 AlipayAlarmRecoveryReceiver 接住，
        // 再转发/拉起支付宝主进程，避免支付宝进程被杀后闹钟广播无人接收。
        intent.setPackage(MODULE_PACKAGE_NAME);
        String nonce = alarmNonce();
        if (nonce != null) {
            intent.putExtra("nonce", nonce);
        }
        return intent;
    }

    /**
     * 闹钟口令：由稳定令牌派生，令牌不变则口令不变，PendingIntent 里的快照始终有效。
     * <p>派生而不是存原文：这个 extra 会跟着 PendingIntent 落进系统闹钟，不该放能直接调 HTTP 的凭据。
     */
    private static String alarmNonce() {
        String token = httpToken;
        if (token == null || token.isEmpty()) {
            return null;
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest((token + ":sesame-alarm").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Throwable t) {
            Log.err(TAG, "alarmNonce err:", t);
            return null;
        }
    }

    private static boolean verifyAlarmNonce(Intent intent) {
        String expected = alarmNonce();
        String given = intent == null ? null : intent.getStringExtra("nonce");
        if (expected == null || given == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                given.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * control 通道鉴权：令牌常数时间比较 + 要求定向投递。
     * <p>{@code getPackage()} 只表示「发送方是否定向」，挡不住伪造；真正拦人的是令牌比较，
     * 定向只决定令牌会不会外泄。
     */
    private static boolean verifyControl(Intent intent) {
        if (intent == null || !HOST_PACKAGE_NAME.equals(intent.getPackage())) {
            return false;
        }
        String token = httpToken;
        String given = intent.getStringExtra("token");
        if (token == null || given == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                given.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 各 op 的最小间隔：探活快，动作为慢，execute 最慢 */
    private static long controlMinInterval(String op) {
        if (op == null) {
            return CONTROL_MIN_INTERVAL_RESTART;
        }
        switch (op) {
            case "status":
                return CONTROL_MIN_INTERVAL_STATUS;
            case "execute":
                return CONTROL_MIN_INTERVAL_EXECUTE;
            case "switchExecute":
                return CONTROL_MIN_INTERVAL_SWITCH_EXECUTE;
            case "openProfile":
                return CONTROL_MIN_INTERVAL_OPEN_PROFILE;
            case "syncAccounts":
                return CONTROL_MIN_INTERVAL_SYNC_ACCOUNTS;
            case "refreshNotice":
                return CONTROL_MIN_INTERVAL_REFRESH_NOTICE;
            case "restart":
            case "reloadConfig":
            default:
                return CONTROL_MIN_INTERVAL_RESTART;
        }
    }

    /** 频控：同一 op 两次请求至少间隔各自窗口，挡住令牌泄露后的批量刷；计时按 op 独立 */
    private static boolean controlRateLimited(String op) {
        String key = op == null ? "" : op;
        long min = controlMinInterval(key);
        java.util.concurrent.atomic.AtomicLong slot = lastControlAt.computeIfAbsent(
                key, k -> new java.util.concurrent.atomic.AtomicLong(0));
        long now = System.currentTimeMillis();
        while (true) {
            long last = slot.get();
            if (last != 0 && now - last < min) {
                return true;
            }
            if (slot.compareAndSet(last, now)) {
                return false;
            }
        }
    }

    /**
     * 受控通道统一入口：广播（{@code sesame.control}）与 HTTP 都从这里进，保证语义与副作用一致。
     * @return null 表示已受理，否则是拒绝原因
     */
    public static String dispatchControl(String op, String userId, String group, String data, boolean exec) {
        if (op == null || !CONTROL_OPS.contains(op)) {
            return "unknown op";
        }
        ApplicationHook hook = self;
        if (hook == null) {
            return "hook not loaded";
        }
        switch (op) {
            case "restart":
                // 带 userId 时只在切到该账号后重载，避免旧账号的保存把新账号的进程带跑一遍
                if (StringUtil.isEmpty(userId) || Objects.equals(UserIdMap.getCurrentUid(), userId)) {
                    hook.restartSelf(exec);
                }
                return null;
            case "reloadConfig":
                reloadAppConfig();
                return null;
            case "pushConfig":
                /*
                 * 模块界面把共享目录里的配置整体推过来：Android 17 上宿主读不到共享目录时，
                 * 由 App 侧代读、宿主写进自己当前可用的目录（可能是私有目录），任务配置不再丢。
                 *
                 * 必须放到后台线程：广播接收器跑在主线程，写几十个 json + 重载配置在
                 * Android 17 的受限存储上可能耗到广播超时，系统会直接杀掉进程且留不下堆栈
                 * （现象就是「打开账号配置后支付宝闪退、日志里搜不到」）。
                 */
                final String payload = data;
                new Thread(() -> {
                    String rejected = applyPushedConfig(payload);
                    if (rejected != null) {
                        Log.record("受控通道拒绝#pushConfig:" + rejected);
                    }
                }, "Sesame-PushConfig").start();
                return null;
            case "execute":
                // 与 restart 同理：带 userId 时只在切到该账号后才跑，避免切号后旧账号的请求跑新账号任务
                if (StringUtil.isEmpty(userId) || Objects.equals(UserIdMap.getCurrentUid(), userId)) {
                    hook.executeGroup(group);
                }
                return null;
            case "manualTask":
                // group 承载手动任务类型；与 execute 一样只在当前账号的后台线程执行
                if (StringUtil.isEmpty(userId) || Objects.equals(UserIdMap.getCurrentUid(), userId)) {
                    hook.executeManualTask(group);
                }
                return null;
            case "switchExecute":
                /*
                 * 跨账号执行：切到 userId 指定的账号跑 group 指定的模块，跑完切回执行前的账号。
                 * <p>group 传逗号分隔的模块 code 列表（多选模块），为空表示全部模块。
                 */
                if (StringUtil.isEmpty(userId)) {
                    return "missing userId";
                }
                AccountSwitchController.requestCrossAccountExecute(userId, splitGroups(group));
                return null;
            case "status":
                hook.replyStatus();
                return null;
            case "syncAccounts":
                // 界面点「刷新账号列表」：让宿主进程重新读取支付宝登录账号并写回公共配置。
                // 反射调用较重，必须丢到后台线程，不能在广播接收的主线程上跑。
                AccountSwitchController.requestAccountSyncNow();
                return null;
            case "refreshNotice":
                /*
                 * 改了「切换账号定时执行」之后刷新状态栏。
                 * <p>多账号设置页的改动是「即时写盘」，不走重载流程，宿主进程这边没人通知，
                 * 通知正文会一直停在旧的「下次执行」时刻，要等下一次任务跑完才更新。
                 * 这里只重算显示内容，不触发任何任务。
                 */
                refreshNoticeForScheduleChange();
                return null;
            case "openProfile":
                openFriendProfile(context, userId);
                return null;
            case "deleteFriend":
                // 好友统计长按「删除好友」：不做规则判定，直接走通讯录同一条删除路径
                if (StringUtil.isEmpty(userId)) {
                    return "missing userId";
                }
                new Thread(() -> {
                    boolean ok = FriendCleanup.deleteFriendById(userId);
                    Log.record((ok ? "删除好友成功#" : "删除好友失败#") + userId);
                }, "Sesame-DeleteFriend").start();
                return null;
            case "refreshCooperateList":
                /*
                 * 设置页点「刷新合种列表」：让宿主进程查一次合种并写回列表文件。
                 * <p>合种条目是「合种 | 日浇水量列表」勾选项的唯一来源，而查询需要宿主进程
                 * 的支付宝上下文（App 进程里发不了这类 RPC），所以由宿主跑。
                 * <p>反射/网络请求较重，必须丢到后台线程，不能在广播接收的主线程上跑。
                 */
                requestCooperateListRefresh(userId);
                return null;
            case "forestQuery":
                // group 承载 method：只接受上面那张表里的值，越界一律拒绝
                if (group == null || !FOREST_QUERY_METHODS.contains(group)) {
                    return "unknown method";
                }
                TestRpc.start("antForest", group, null);
                return null;
            case "energyDynamic":
                // 设置页「同步支付宝数据」：拉取能量到账明细写入 energy 日志，供钉钉侧核贴读取
                new Thread(() -> {
                    try {
                        int lines = AntForestEnergyLog.sync(UserIdMap.getCurrentUid());
                        Log.record("能量动态同步完成#" + lines + "条");
                    } catch (Throwable th) {
                        Log.error(TAG, "energyDynamic err:");
                        Log.printStackTrace(TAG, th);
                    }
                }, "Sesame-EnergyDynamic").start();
                return null;
            case "walkPath":
                if (group == null || !WALK_PATH_METHODS.contains(group)) {
                    return "unknown method";
                }
                if ("clearCustomWalkPathIdQueue".equals(group)) {
                    TestRpc.start("clearCustomWalkPathIdQueue", null, "setCustomWalkPathIdQueue");
                } else if ("addCustomWalkPathIdQueue".equals(group)) {
                    if (StringUtil.isEmpty(data)) {
                        return "missing data";
                    }
                    TestRpc.start("addCustomWalkPathIdQueue", data, "setCustomWalkPathIdQueue");
                } else {
                    if (StringUtil.isEmpty(data)) {
                        return "missing data";
                    }
                    TestRpc.start("addCustomWalkPathId", data, "setCustomWalkPathIdList");
                }
                return null;
            default:
                return "unknown op";
        }
    }

    /**
     * 接收模块界面推送的配置：{@code {"files":{"config/config_common.json":"<原文>", ...}}}。
     * <p>Android 17 上宿主可能完全读写不了共享目录，App 侧（有「所有文件访问」）代读配置后
     * 走广播推过来，由宿主写进自己当前可用的目录，任务配置不再因为存储受限而丢失。
     */
    private static String applyPushedConfig(String data) {
        if (StringUtil.isEmpty(data)) {
            return "missing data";
        }
        try {
            org.json.JSONObject root = new org.json.JSONObject(data);
            org.json.JSONObject files = root.optJSONObject("files");
            if (files == null) {
                return "missing files";
            }
            int written = 0;
            java.util.Iterator<String> keys = files.keys();
            while (keys.hasNext()) {
                String rel = keys.next();
                String content = files.optString(rel, "");
                // 只允许写当前目录下的相对路径，挡住越权与超大载荷
                if (StringUtil.isEmpty(rel) || rel.startsWith("/") || rel.contains("..")
                        || content.length() > 256 * 1024) {
                    continue;
                }
                java.io.File target = new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, rel);
                // 内容一致就不重写：主界面每次 onPause 都会整包推送，重复写盘点会成倍放大 IO
                String existing = target.isFile() ? FileUtil.readFromFile(target) : null;
                if (!content.equals(existing) && FileUtil.write2File(content, target)) {
                    written++;
                }
            }
            reloadAppConfig();
            Log.record("已接收界面推送的配置#" + written + "个文件");
            return null;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + " applyPushedConfig", t);
            return "bad payload";
        }
    }

    private static boolean subProcessCaptureInstalled = false;
    private static android.os.FileObserver captureConfigObserver;

    /** 小程序常运行在独立进程：只装只读抓包能力，不初始化主进程任务与 RPC 调试入口。 */
    private static synchronized void installSubProcessCapture(XC_LoadPackage.LoadPackageParam lpparam) {
        if (subProcessCaptureInstalled) {
            return;
        }
        subProcessCaptureInstalled = true;
        ClassLoader childLoader = lpparam.classLoader;
        String childProcess = lpparam.processName;
        try {
            AppConfig.load();
            // 抓包默认关闭。原先每个子进程启动都立即 hook 30 多个宿主网络类，
            // 支付宝一次冷启动会拉起多个子进程，叠加起来就是明显的启动卡顿；
            // 现在关闭时只留一个轻量文件监听（用于开关打开后补装），其余什么都不装。
            installChildCaptureObserver(childLoader, childProcess);
            if (miniDebugEnabled()) {
                scheduleChildCaptureInstall(childLoader, childProcess);
            }
            Log.i(TAG, "child capture observer installed: " + childProcess);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + " child capture", t);
        }
    }

    /** 子进程：监听公共配置变化，抓包开关打开后立即补装 Hook，关闭时复位 WebView 调试 */
    private static void installChildCaptureObserver(final ClassLoader childLoader, final String childProcess) {
        try {
            // App 的配置保存与这里共享同一文件。inotify 监听比周期轮询更及时，也不会在关闭时空转。
            captureConfigObserver = new android.os.FileObserver(FileUtil.MAIN_DIRECTORY_FILE.getAbsolutePath(),
                    android.os.FileObserver.CLOSE_WRITE | android.os.FileObserver.MOVED_TO
                            | android.os.FileObserver.CREATE) {
                @Override
                public void onEvent(int event, String path) {
                    if (!"appConfig.json".equals(path)) {
                        return;
                    }
                    try {
                        AppConfig.load();
                        if (miniDebugEnabled()) {
                            MiniProgramCaptureHook.install(childLoader, childProcess, ApplicationHook::miniDebugEnabled);
                            ensureDeferredNetworkHook();
                        } else {
                            MiniProgramCaptureHook.resetWebViewDebugging();
                        }
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + " child capture reload", t);
                    }
                }
            };
            captureConfigObserver.startWatching();
        } catch (Throwable t) {
            Log.printStackTrace(TAG + " child capture observer", t);
        }
    }

    /** 子进程里延迟安装抓包 Hook：启动时开关已打开也不要挤在冷启动路径上 */
    private static void scheduleChildCaptureInstall(final ClassLoader childLoader, final String childProcess) {
        long delay = DevicePerf.deferredHookDelayMs(context);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (!miniDebugEnabled()) {
                    return;
                }
                MiniProgramCaptureHook.install(childLoader, childProcess, ApplicationHook::miniDebugEnabled);
                ensureDeferredNetworkHook();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#延迟安装子进程抓包 Hook", t);
            }
        }, delay);
    }

    /** PC 调试或手动小程序会话任一开启即记录；手动会话不会开放 RPC 调试门禁。 */
    static boolean miniDebugEnabled() {
        try {
            return Boolean.TRUE.equals(AppConfig.INSTANCE.getEnableDebugLog())
                    || (Boolean.TRUE.equals(AppConfig.INSTANCE.getGameAutoCapture())
                    && Boolean.TRUE.equals(AppConfig.INSTANCE.getGameCaptureActive()));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean deferredNetworkHookInstalled = false;

    /** 仅在抓包开启时监听延迟加载的目标类，避免关闭状态下拖慢宿主每一次类加载。 */
    private static synchronized void ensureDeferredNetworkHook() {
        if (deferredNetworkHookInstalled || !miniDebugEnabled()) {
            return;
        }
        deferredNetworkHookInstalled = true;
        try {
            XC_MethodHook callback = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object result = param.getResult();
                    if (result instanceof Class) {
                        MiniProgramCaptureHook.onClassLoaded((Class<?>) result);
                    }
                }
            };
            XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", callback);
            XposedBridge.hookAllMethods(BaseDexClassLoader.class, "loadClass", callback);
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 把逗号分隔的模块 code 列表拆成数组 */
    private static List<String> splitGroups(String group) {
        List<String> groups = new java.util.ArrayList<>();
        if (StringUtil.isEmpty(group)) {
            return groups;
        }
        for (String item : group.split(",")) {
            if (item != null && !item.trim().isEmpty()) {
                groups.add(item.trim());
            }
        }
        return groups;
    }

    /** UI 侧改完共享配置后通知本进程重读：只重读 AppConfig，不重挂 Model hook */
    private static void reloadAppConfig() {
        try {
            AppConfig.load();
            // PC 调试仍只受原「抓包记录」开关控制；手动抓包不会安装 RPC 执行入口或共享令牌。
            if (Boolean.TRUE.equals(AppConfig.INSTANCE.getEnableDebugLog())) {
                installRpcRecordHook();
                installMtopDumpHooks(classLoader);
                String mirrorToken = resolveHttpToken();
                if (!mirrorToken.isEmpty()) {
                    syncLegacyHttpToken(mirrorToken);
                }
            } else {
                uninstallRpcRecordHook();
            }
            if (miniDebugEnabled()) {
                MiniProgramCaptureHook.install(classLoader, processName, ApplicationHook::miniDebugEnabled);
                ensureDeferredNetworkHook();
            } else {
                // Hook 保留但回调实时读开关；停止后立即断记并关闭 WebView 调试。
                MiniProgramCaptureHook.resetWebViewDebugging();
            }
            // 令牌副本跟随抓包开关：关掉调试就立刻删副本，不留到进程重启
            if (!Boolean.TRUE.equals(AppConfig.INSTANCE.getEnableDebugLog())) {
                removeMirrorTokenFile();
            }
            Log.i(TAG, "reload AppConfig from UI");
        } catch (Throwable th) {
            Log.err(TAG, "sesame reloadConfig err:", th);
        }
    }

    /** 跑一轮任务；执行前必须重载配置，否则「刚开启的模块点了执行却不跑」 */
    private void executeGroup(String groupCode) {
        new Thread(() -> {
            try {
                ConfigV2.load(UserIdMap.getCurrentUid());
                ModelGroup requestedGroup = StringUtil.isEmpty(groupCode) ? null : ModelGroup.getByCode(groupCode);
                if (ModelGroup.BASE == requestedGroup || ModelGroup.FRIEND == requestedGroup) {
                    // 静态置位：分组启动会重建模型实例，实例字段上的标志位会丢
                    FriendCleanupModel.requestForceRun();
                    FriendAddRunner.clearIntervalGate();
                }
                if (StringUtil.isEmpty(groupCode)) {
                    initHandler(false);
                } else if (ModelGroup.BASE == requestedGroup) {
                    ModelTask.stopAllTask();
                    // 同分组分支：先打提示，避免被森林的同步执行挡在后面
                    Log.record("开始执行全部任务");
                    ModelTask.startAllTask(false);
                } else {
                    ModelTask.stopAllTask();
                    // 先打"开始"再启动：森林 isSync=true 会同步阻塞到跑完，放在后面会晚很久才出现
                    Log.record("开始执行分组【" + ModelGroup.getName(groupCode) + "】任务");
                    int count = ModelTask.startGroupTask(groupCode);
                    if (count == 0) {
                        Log.record("分组【" + ModelGroup.getName(groupCode) + "】无可执行任务");
                    }
                }
            } catch (Throwable th) {
                Log.printStackTrace(TAG, th);
            }
        }, "Sesame-Execute").start();
    }

    /** 手动按钮与分组执行共用配置加载时机，但绝不进入自动任务调度链。 */
    private void executeManualTask(String task) {
        new Thread(() -> {
            try {
                ConfigV2.load(UserIdMap.getCurrentUid());
                ManualTaskRunner.run(task);
            } catch (Throwable th) {
                Log.printStackTrace(TAG, th);
            }
        }, "Sesame-ManualTask").start();
    }

    /** 回一条「宿主在线」给模块 App：必须定向，否则第三方伪造也能让 App 误判宿主活着 */
    private void replyStatus() {
        sendStatusBroadcast(context);
    }

    /** 启动风暴判定窗口：这段时间内多次进程启动视为宿主被反复拉起（常见于恢复别版本配置后） */
    private static final long BOOT_STORM_WINDOW_MS = 3 * 60_000L;
    /** 窗口内启动次数达到该值即判定为启动风暴 */
    private static final int BOOT_STORM_THRESHOLD = 3;
    private static volatile boolean bootStormChecked;
    private static volatile boolean bootStormDetected;
    private static volatile int bootStormCount;

    /**
     * 每个进程只统计一次：把本次启动时间追加到 {@code boot_starts.txt}，
     * 并只保留窗口内的记录。判定结果用于跳过一轮自动执行与保活唤醒，打断「越重启越忙」的循环。
     */
    private static void checkBootStormOnce() {
        if (bootStormChecked) {
            return;
        }
        bootStormChecked = true;
        try {
            java.io.File file = new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, "boot_starts.txt");
            long now = System.currentTimeMillis();
            java.util.List<Long> stamps = new java.util.ArrayList<>();
            if (file.exists()) {
                String text = FileUtil.readFromFile(file);
                if (!StringUtil.isEmpty(text)) {
                    for (String line : text.split("\n")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        try {
                            long stamp = Long.parseLong(trimmed);
                            if (now - stamp <= BOOT_STORM_WINDOW_MS) {
                                stamps.add(stamp);
                            }
                        } catch (NumberFormatException ignored) {
                            // 脏行直接丢弃，不影响判定
                        }
                    }
                }
            }
            stamps.add(now);
            StringBuilder builder = new StringBuilder();
            for (Long stamp : stamps) {
                builder.append(stamp).append('\n');
            }
            FileUtil.write2File(builder.toString(), file);
            bootStormCount = stamps.size();
            bootStormDetected = stamps.size() >= BOOT_STORM_THRESHOLD;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#启动风暴检测", t);
        }
    }

    /**
     * 保活钉钉（com.alibaba.android.rimet）：按公共配置的开关与间隔检查并尝试拉起。
     * 与钉钉侧 DdHostEntry.startKeepAlive 互为对端，组成双向守护。仅在支付宝主进程生效。
     */
    private static void startKeepAliveRimet() {
        try {
            if (context == null || processName == null
                    || !processName.equals(context.getPackageName())) {
                return;
            }
            // 启动风暴期间不主动拉起对端：对端被拉起又会唤醒本进程，只会让重启更频繁
            if (bootStormDetected) {
                Log.record("KeepAlive Rimet 启动风暴保护中，暂缓唤醒对端");
                return;
            }
            java.io.File ownHeartbeat =
                    new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, "keepalive_heartbeat");
            java.io.File otherHeartbeat = KeepAliveHelper.getDingTalkHeartbeatFile();
            // 钉钉主进程里稳定存在的导出接收器（7.6.55 / 8.2.0 / 9.0.5 均核对过）
            java.util.List<KeepAliveHelper.WakeTarget> targets = new java.util.ArrayList<>();
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.smallwidgetsdk.checkin.CheckInWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.smallwidgetsdk.general.GeneralDynamicWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            targets.add(new KeepAliveHelper.WakeTarget("com.alibaba.android.rimet",
                    "com.alibaba.android.calendar.appwidget.provider.TodayCalendarWidgetProvider",
                    "dingtalk.appwidget.action.DINGTALK_APPWIDGET_UPDATE"));
            KeepAliveHelper.start(context, "com.alibaba.android.rimet",
                    ownHeartbeat, otherHeartbeat, targets,
                    new KeepAliveHelper.Source() {
                        @Override
                        public boolean enabled() {
                            return AccountSwitchConfig.isKeepAliveRimetEnabled();
                        }

                        @Override
                        public int intervalMinutes() {
                            return AccountSwitchConfig.getKeepAliveIntervalMinutes();
                        }
                    },
                    message -> Log.record("KeepAlive Rimet " + message));
        } catch (Throwable t) {
            Log.record("KeepAlive Rimet 启动失败: " + t);
            Log.printStackTrace("KeepAlive Rimet#启动失败", t);
        }
    }

    /**
     * 模块与宿主使用同一个 APK 即内嵌；分别从不同 APK 加载即本地模块。
     * <p>仅靠 {@code moduleApkPath == hostCodePath} 判定会误伤 NPatch 集成/便携内置模式：
     * 该模式把模块放在宿主 {@code assets/npatch/modules/} 下，框架上报的模块 sourceDir
     * 不一定等于宿主 base.apk，于是被误判成「本地」。这里改为「宿主 assets 内嵌标记、
     * 框架释放目录（code_cache/mods）、同 APK 路径」三重判定，并打印决策日志便于后续核对。
     */
    private static String getRuntimeInjectionMode(Context ctx) {
        String modulePath = runtimeModuleApkPath;
        String hostPath = null;
        if (ctx != null) {
            try {
                hostPath = ctx.getPackageCodePath();
            } catch (Throwable ignored) {
            }
        }
        // 1) 宿主 assets 里存在内嵌模块标记 → 内嵌（NPatch 集成/便携内置等）
        if (ctx != null && hasEmbeddedModuleMarker(ctx)) {
            Log.i(TAG, "运行环境#注入模式=内嵌（宿主assets含内嵌模块标记） module=" + modulePath + " host=" + hostPath);
            return "内嵌";
        }
        // 2) NPatch 集成/内嵌模式的运行时特征：框架把内嵌模块释放到宿主
        //    cache/code_cache/mods/<模块包名>/<hash>.apk，并从 code_cache 加载已剥离 assets
        //    模块的宿主副本。因此「assets 含 npatch/modules 标记」在释放后失效、「模块与宿主
        //    同 APK」也不成立（两条旧规则都会落空而误判为本地）。命中该释放目录即内嵌。
        if (modulePath != null && !modulePath.isEmpty()) {
            String p = modulePath.replace('\\', '/');
            if (p.contains("/code_cache/mods/") || p.contains("/mods/" + MODULE_PACKAGE_NAME + "/")) {
                Log.i(TAG, "运行环境#注入模式=内嵌（框架释放目录） module=" + modulePath + " host=" + hostPath);
                return "内嵌";
            }
        }
        // 3) 模块与宿主同一个 APK → 内嵌
        if (modulePath != null && !modulePath.isEmpty()
                && hostPath != null && !hostPath.isEmpty()) {
            try {
                String moduleCanonical = new java.io.File(modulePath).getCanonicalPath();
                String hostCanonical = new java.io.File(hostPath).getCanonicalPath();
                if (moduleCanonical.equals(hostCanonical)) {
                    Log.i(TAG, "运行环境#注入模式=内嵌（同APK） module=" + moduleCanonical + " host=" + hostCanonical);
                    return "内嵌";
                }
            } catch (Throwable ignored) {
            }
        }
        // 框架没上报模块路径时无法可靠判定，让 UI 只显示框架名，不硬写「本地」
        if (modulePath == null || modulePath.isEmpty()) {
            Log.i(TAG, "运行环境#注入模式=未知（模块路径为空） host=" + hostPath);
            return null;
        }
        Log.i(TAG, "运行环境#注入模式=本地 module=" + modulePath + " host=" + hostPath);
        return "本地";
    }

    /** 宿主 assets 中是否存在内嵌模块标记（NPatch 集成模式：assets/npatch/modules/）。 */
    private static boolean hasEmbeddedModuleMarker(Context ctx) {
        try {
            String[] list = ctx.getAssets().list("npatch/modules");
            if (list != null && list.length > 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 激活/探活的统一回包：定向到模块包 + 带令牌，App 侧据此确认这是宿主发的而不是第三方伪造的。
     * <p>静态是因为现代框架的模块加载早于 Service.onCreate，那时还拿不到当前实例上的 {@code context}。
     */
    private static void sendStatusBroadcast(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            // 令牌可能尚未解析（Service.onCreate 早于 runInit），先取一次，否则回包缺令牌会被 App 丢掉
            if (httpToken == null) {
                resolveHttpToken();
            }
            String token = httpToken;
            // 空令牌的回包会被 App 当成伪造消息丢掉，宁可不发也要留一条日志
            if (token == null || token.isEmpty()) {
                Log.record("状态回包未发送#令牌不可用，App 会显示未激活");
                return;
            }
            Intent reply = new Intent(ACTION_STATUS_REPLY);
            reply.setPackage(MODULE_PACKAGE_NAME);
            reply.putExtra("token", token);
            reply.putExtra("frameworkInfoKnown", runtimeFrameworkName != null);
            if (runtimeFrameworkName != null) {
                reply.putExtra("frameworkName", runtimeFrameworkName);
            }
            reply.putExtra("frameworkRootKnown", runtimeFrameworkRootKnown);
            reply.putExtra("frameworkRoot", runtimeFrameworkRoot);
            String injectionMode = null;
            try {
                injectionMode = getRuntimeInjectionMode(ctx);
            } catch (Throwable th) {
                // 注入模式只是展示信息，识别失败不能连带丢掉宿主在线回包。
                Log.err(TAG, "detect runtime injection mode err:", th);
            }
            if (injectionMode != null) {
                reply.putExtra("frameworkInjection", injectionMode);
            }
            ctx.sendBroadcast(reply);
        } catch (Throwable th) {
            Log.err(TAG, "sesame sendBroadcast status err:", th);
        }
    }

    // ===== 云备份：任务执行完成后自动触发 =====
    /** 「整轮结束检查」是否已排期：模型逐个收尾，只保留一次待办即可 */
    private static final java.util.concurrent.atomic.AtomicBoolean cloudBackupCheckPending =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 上次通知模块备份的时刻：两轮任务间隔很短时不必反复上传 */
    private static final java.util.concurrent.atomic.AtomicLong lastCloudBackupRequestAt =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /** 收尾后静默观察多久：模块之间本来就有短暂空窗，立即判断会把「中场」当成「整轮结束」 */
    private static final long CLOUD_BACKUP_AFTER_TASK_DELAY_MS = 90_000L;
    /** 自动触发的硬性最小间隔，与模块侧 30 分钟的兜底保持一致 */
    private static final long CLOUD_BACKUP_REQUEST_MIN_INTERVAL_MS = 30 * 60_000L;

    /**
     * 模型任务收尾时调用：延迟检查整轮是否真的跑完，再通知模块 App 执行云备份。
     * <p>只发触发广播，上传由模块进程完成 —— 宿主进程不该在跑完任务后再挂着一条大流量请求。
     */
    public static void scheduleCloudBackupAfterTasks() {
        try {
            AppConfig config = AppConfig.INSTANCE;
            if (!Boolean.TRUE.equals(config.getCloudBackupEnabled())
                    || !Boolean.TRUE.equals(config.getCloudBackupAfterTask())
                    || StringUtil.isEmpty(config.getCloudBackupUrl())) {
                return;
            }
            if (!cloudBackupCheckPending.compareAndSet(false, true)) {
                return;
            }
            Handler handler = mainHandler;
            if (handler == null) {
                cloudBackupCheckPending.set(false);
                return;
            }
            handler.postDelayed(() -> {
                cloudBackupCheckPending.set(false);
                try {
                    if (io.github.daqinshihuang.sesame.data.task.ModelTask.isAnyTaskRunning()) {
                        // 还有模块在跑（例如同步任务刚结束又来一轮），交给最后一次收尾重新排期
                        return;
                    }
                    requestCloudBackup("任务执行完成");
                } catch (Throwable t) {
                    Log.printStackTrace(TAG + "#云备份检查", t);
                }
            }, CLOUD_BACKUP_AFTER_TASK_DELAY_MS);
        } catch (Throwable t) {
            cloudBackupCheckPending.set(false);
            Log.printStackTrace(TAG + "#云备份排期", t);
        }
    }

    /** 定向通知模块 App 执行上传；令牌与 App 侧共享目录里的副本比对通过才会被受理 */
    private static void requestCloudBackup(String reason) {
        Context ctx = context;
        if (ctx == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = lastCloudBackupRequestAt.get();
        if (last > 0 && now - last < CLOUD_BACKUP_REQUEST_MIN_INTERVAL_MS) {
            return;
        }
        // 模块 App 在共享目录里维护的云备份令牌；没有时退回本进程的 HTTP 令牌
        String token = readCloudBackupToken();
        if (token == null || token.isEmpty()) {
            if (httpToken == null) {
                resolveHttpToken();
            }
            token = httpToken;
        }
        if (token == null || token.isEmpty()) {
            Log.record("云备份：令牌不可用，已跳过本次触发");
            return;
        }
        if (!lastCloudBackupRequestAt.compareAndSet(last, now)) {
            return;
        }
        try {
            Intent intent = new Intent(
                    io.github.daqinshihuang.sesame.util.CloudBackupManager.ACTION_REQUEST);
            // 必须定向：令牌不能投给任意注册了同名 action 的应用
            intent.setPackage(MODULE_PACKAGE_NAME);
            intent.putExtra(io.github.daqinshihuang.sesame.util.CloudBackupManager.EXTRA_TOKEN, token);
            intent.putExtra(io.github.daqinshihuang.sesame.util.CloudBackupManager.EXTRA_REASON, reason);
            ctx.sendBroadcast(intent);
            Log.record("云备份：已通知模块执行备份（" + reason + "）");
        } catch (Throwable t) {
            Log.err(TAG, "云备份触发失败:", t);
        }
    }

    /** 读取模块 App 写在共享目录里的云备份触发令牌 */
    private static String readCloudBackupToken() {
        try {
            java.io.File file = new java.io.File(FileUtil.MAIN_DIRECTORY_FILE,
                    io.github.daqinshihuang.sesame.util.CloudBackupScheduler.SHARED_TOKEN_FILE_NAME);
            if (!file.exists()) {
                return null;
            }
            String token = FileUtil.readFromFile(file);
            return token == null ? null : token.trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 账号列表同步结果回包：界面点「刷新账号列表」后，宿主同步完成时定向回一条结果。
     * <p>没有这条回包时，界面只能靠「列表内容有没有变」判断同步是否成功：
     * 列表本来就没有新账号时内容不变，界面会一直等到超时，并误报「支付宝没在运行」。
     */
    public static void replyAccountSync(boolean success, int count, String message) {
        Context ctx = context;
        if (ctx == null) {
            return;
        }
        try {
            if (httpToken == null) {
                resolveHttpToken();
            }
            String token = httpToken;
            if (token == null || token.isEmpty()) {
                Log.record("账号列表同步回包未发送#令牌不可用");
                return;
            }
            Intent reply = new Intent(ACTION_ACCOUNT_SYNC_REPLY);
            reply.setPackage(MODULE_PACKAGE_NAME);
            reply.putExtra("token", token);
            reply.putExtra("success", success);
            reply.putExtra("count", count);
            if (message != null) {
                reply.putExtra("message", message);
            }
            ctx.sendBroadcast(reply);
        } catch (Throwable th) {
            Log.err(TAG, "sesame sendBroadcast accountsync err:", th);
        }
    }

    private static int getPendingIntentFlag() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        } else {
            return PendingIntent.FLAG_UPDATE_CURRENT;
        }
    }

    public static Object getMicroApplicationContext() {
        if (microApplicationContextObject == null) {
            return microApplicationContextObject = XHelpers.callMethod(XHelpers.callStaticMethod(XHelpers.findClass("com.alipay.mobile.framework.AlipayApplication", classLoader), "getInstance"), "getMicroApplicationContext");
        }
        return microApplicationContextObject;
    }

    public static Object getServiceObject(String service) {
        Object cached = serviceObjectCache.get(service);
        if (cached != null) {
            return cached;
        }
        try {
            Object obj = XHelpers.callMethod(getMicroApplicationContext(), "findServiceByInterface", service);
            if (obj != null) {
                serviceObjectCache.put(service, obj);
            }
            return obj;
        } catch (Throwable th) {
            Log.err(TAG, "getServiceObject err", th);
        }
        return null;
    }

    public static Object getUserObject() {
        try {
            return XHelpers.callMethod(getServiceObject(XHelpers.findClass("com.alipay.mobile.personalbase.service.SocialSdkContactService", classLoader).getName()), "getMyAccountInfoModelByLocal");
        } catch (Throwable th) {
            Log.err(TAG, "getUserObject err", th);
        }
        return null;
    }

    public static String getUserId() {
        try {
            Object userObject = getUserObject();
            if (userObject != null) {
                return (String) XHelpers.getObjectField(userObject, "userId");
            }
        } catch (Throwable th) {
            Log.err(TAG, "getUserId err", th);
        }
        return null;
    }

    public static void reLogin() {
        // mainHandler / context 只在 Service onCreate hook 内赋值；先取局部快照，避免读到半初始化状态或 NPE
        Handler handler = mainHandler;
        Context ctx = context;
        if (handler == null || ctx == null) {
            Log.record("跳过重登录：mainHandler/context 尚未就绪");
            return;
        }
        handler.post(() -> {
            if (reLoginCount.get() < 5) {
                execDelayedHandler(reLoginCount.getAndIncrement() * 5000L);
            } else {
                execDelayedHandler(Math.max(BaseModel.getCheckInterval().getValue(), 180_000));
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setClassName(ClassUtil.PACKAGE_NAME, ClassUtil.CURRENT_USING_ACTIVITY);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            offline = true;
            ctx.startActivity(intent);
        });
    }

    private class AlipayBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (action == null) {
                return;
            }
            switch (action) {
                case ACTION_PAIR_REQUEST:
                    handlePairRequest(context, intent);
                    return;
                case ACTION_ALARM_EXECUTE:
                    // 系统闹钟由 PendingIntent 代发，拿不到发送方 uid，只能靠 extra 里的 nonce 认
                    if (!verifyAlarmNonce(intent)) {
                        Log.record("定时唤醒校验失败，已忽略");
                        return;
                    }
                    // 深睡唤醒：WiFi/移动数据无线电可能还在省电，先主动叫起来并等网络就绪再跑任务，
                    // 否则请求打在链路空档上，宿主会弹「连接失败，请确认网络设置」
                    new Thread(() -> {
                        try {
                            // 必须在任务链之前清空，确保 00:00 后这一轮立即使用重置结果。
                            resetBlacklistsIfDue();
                            acquireWifiLock();
                            awaitNetworkBeforeExec(WAKEUP_NETWORK_WAIT_MS);
                            executeGroup(null);
                            // executeGroup 是异步起线程的，这里不能立刻放锁；到点仍在运行会自动续期。
                            releaseWifiLockLater(WAKEUP_WIFI_LOCK_HOLD_MS);
                            NetworkUtil.releaseWakeRequest();
                        } catch (Throwable th) {
                            Log.printStackTrace(TAG, th);
                        }
                    }, "Sesame-AlarmExec").start();
                    return;
                case ACTION_CONTROL:
                    // uid 白名单在 API 34 以下取不到发送方，只能当补充；令牌才是这条通道的门
                    if (!isTrustedBroadcastSender(context, this)) {
                        Log.record("受控通道来源不可信，已忽略");
                        return;
                    }
                    if (!verifyControl(intent)) {
                        long now = System.currentTimeMillis();
                        long last = lastControlTokenFailureLogAt.get();
                        if ((last == 0 || now - last >= CONTROL_TOKEN_FAILURE_LOG_INTERVAL)
                                && lastControlTokenFailureLogAt.compareAndSet(last, now)) {
                            Log.record("受控通道令牌校验失败，已忽略；重复失败将按分钟折叠");
                        } else {
                            Log.debug("受控通道令牌校验失败，已忽略（重复记录已折叠）");
                        }
                        // 旧令牌查询原本一律静默丢弃，App 收不到状态回包就永远不知道需要重配对。
                        // 仅 status 回送宿主当前状态，不执行任何受控动作；App 校验不符后会主动补配对。
                        if ("status".equals(intent.getStringExtra("op"))) {
                            sendStatusBroadcast(context);
                        }
                        return;
                    }
                    String op = intent.getStringExtra("op");
                    // 每个 op 各有窗口（status 2s / restart 10s / execute 60s / openProfile 5s），
                    // 探活不会挤掉动作，动作之间也互不影响
                    if (controlRateLimited(op)) {
                        Log.record("受控通道触发过于频繁，已忽略#" + op);
                        return;
                    }
                    String rejected = dispatchControl(op,
                            intent.getStringExtra("userId"),
                            intent.getStringExtra("group"),
                            intent.getStringExtra("data"),
                            intent.getBooleanExtra("exec", false));
                    if (rejected != null) {
                        Log.record("受控通道拒绝#" + op + ":" + rejected);
                    }
                    return;
                default:
                    Log.i("sesame broadcast ignored action:" + action);
            }
        }
    }

    /**
     * 配对：App 发 challenge，宿主把当前令牌定向回给 App 包。
     * <p>故意不校验令牌——App 还没有令牌，这正是它拿令牌的途径。安全性来自回包定向
     * 与令牌只在宿主私有目录，刷屏由 60 秒频控兜住。
     */
    private void handlePairRequest(Context ctx, Intent intent) {
        try {
            long now = System.currentTimeMillis();
            long last = lastPairAt.get();
            if (last != 0 && now - last < PAIR_MIN_INTERVAL) {
                return;
            }
            lastPairAt.set(now);
            String challenge = intent.getStringExtra("challenge");
            if (StringUtil.isEmpty(challenge)) {
                return;
            }
            String token = httpToken;
            if (token == null) {
                token = resolveHttpToken();
            }
            if (StringUtil.isEmpty(token)) {
                Log.record("配对失败：本进程尚无可用令牌");
                return;
            }
            Intent result = new Intent(ACTION_PAIR_RESULT);
            result.setPackage(MODULE_PACKAGE_NAME);
            result.putExtra("token", token);
            result.putExtra("challenge", challenge);
            // 端口可能不是 8080（被占用时会换备用端口），模块 App 拉日志要用实际值
            if (httpPort > 0) {
                result.putExtra("port", httpPort);
            }
            ctx.sendBroadcast(result);
            Log.record("已响应对口请求");
        } catch (Throwable th) {
            Log.err(TAG, "handlePairRequest err:", th);
        }
    }

    /**
     * 校验广播发送方是否可信。Receiver 必须导出（模块 App 与支付宝不同 UID），
     * 所以「任意应用都能触发 restart」只能在这里按发送方 uid 拦。
     * <p>白名单：本进程、模块 App、adb shell。uid 取自 Android 14+ 的 getSentFromUid()，
     * 低版本与 {@code Process.INVALID_UID}（系统代发，如闹钟触发的定时执行）一律放行，否则定时任务失效。
     * @return true 表示可信
     */
    private static boolean isTrustedBroadcastSender(Context context, BroadcastReceiver receiver) {
        try {
            // 发送方 uid 只有 Android 14+ 的 getSentFromUid 能取到；低版本无从判定，放行保持原行为
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                return true;
            }
            int uid = receiver.getSentFromUid();
            if (uid == Process.myUid() || uid == SHELL_UID) {
                return true;
            }
            if (uid == Process.INVALID_UID) {
                // 系统代发的广播（如闹钟到点触发 PendingIntent 的定时执行）取不到来源；
                // 这里放行以免定时任务失效，是本校验唯一的松口。属正常路径，明细只在抓包日志里留痕
                Log.debug("广播来源无法判定，按放行处理");
                return true;
            }
            String[] packages = context.getPackageManager().getPackagesForUid(uid);
            if (packages != null) {
                for (String pkg : packages) {
                    if (MODULE_PACKAGE_NAME.equals(pkg)) {
                        return true;
                    }
                }
            }
            Log.record("广播发送方不可信，已忽略#uid=" + uid);
            return false;
        } catch (Throwable t) {
            // 校验本身出错时放行：宁可退回改动前的行为，也不让 restart/reloadConfig 这类正常
            // 流程因校验异常而失效（出错原因已记日志，便于排查）
            Log.err(TAG, "校验广播发送方失败:", t);
            return true;
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerBroadcastReceiver(Context context) {
        try {
            if (broadcastReceiverRegistered && broadcastReceiver != null) {
                try {
                    context.unregisterReceiver(broadcastReceiver);
                    broadcastReceiverRegistered = false;
                } catch (Throwable t) {
                    Log.err(TAG, "hook unregisterBroadcastReceiver err:", t);
                }
            }

            // 只留三条：配对（无令牌可用，回包定向）、闹钟（nonce 校验）、受控通道（令牌 + 定向）。
            // 原来的 restart/execute/reLogin/status/rpctest/reloadConfig/openProfile 七条全部并入
            // control，任意应用注册同名 action 也拿不到令牌，触发不了任何动作。
            IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction(ACTION_PAIR_REQUEST);
            intentFilter.addAction(ACTION_ALARM_EXECUTE);
            intentFilter.addAction(ACTION_CONTROL);

            broadcastReceiver = new AlipayBroadcastReceiver();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(broadcastReceiver, intentFilter);
            }
            broadcastReceiverRegistered = true;
        } catch (Throwable th) {
            Log.err(TAG, "hook registerBroadcastReceiver err:", th);
        }
    }

    /**
     * 在宿主（支付宝）进程内打开指定好友的个人主页。
     * <p>必须由本进程发起：模块 App 发的 {@code alipays://} 调用方不是支付宝自身，
     * 会被 {@code appSchemeCheck} 判为不可信而拦掉。
     * @param userId 好友的支付宝 userId
     */
    /**
     * 设置页点「刷新合种列表」：后台线程里查一次合种并写回列表文件。
     * <p>查询需要宿主进程的支付宝上下文（App 进程发不了这类 RPC），故由宿主执行。
     *
     * @param userId 目标账号 uid；为空表示用宿主当前账号
     */
    private static void requestCooperateListRefresh(String userId) {
        new Thread(() -> {
            try {
                String uid = StringUtil.isEmpty(userId) ? UserIdMap.getCurrentUid() : userId;
                if (StringUtil.isEmpty(uid)) {
                    Log.record("刷新合种列表失败#没有可用账号");
                    return;
                }
                Log.record("开始刷新合种列表#" + uid);
                ProtectEcology.refreshCooperateList(uid);
            } catch (Throwable t) {
                Log.err("ApplicationHook", "刷新合种列表异常:", t);
            }
        }).start();
    }

    /**
     * 打开好友主页。
     * <p>只允许站内已拉黑名单之外的好友：名单外的 userId 会被 {@code appSchemeCheck} 判为不可信而拦掉。
     * @param userId 好友的支付宝 userId
     */
    private static void openFriendProfile(Context context, String userId) {
        // 兜底广播进来时标记可能还留着（resume 那条路没走通），先清掉：
        // 否则下一次任意页面 resume 会把同一个好友再弹一次。
        new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, PENDING_PROFILE_FILE).delete();
        if (StringUtil.isEmpty(userId)) {
            Log.record("打开好友主页失败#缺少userId");
            return;
        }
        // userId 直接拼进 alipays:// 的查询串，放任任意字符等于把拼串权交给调用方
        if (!USER_ID_PATTERN.matcher(userId).matches()) {
            Log.record("打开好友主页失败#userId 格式非法");
            return;
        }
        // 模块 App 冷启动时会补发几次广播，这里对同一好友做去重，避免重复弹页
        long now = System.currentTimeMillis();
        if (userId.equals(lastProfileUserId) && now - lastProfileTime < 8000) {
            return;
        }
        lastProfileUserId = userId;
        lastProfileTime = now;
        // 标记本次跳转：紧随其后创建的容器页就是好友页，需要接管并关掉上一个好友页
        profileOpenExpectAt = now;
        // 好友主页是 appId=20002167 的小程序页 profilePage。
        // 走 alipays:// scheme 会多起 SchemeLauncherActivity / LauncherActivity 两个空窗口
        // （小窗、分屏下每个 Activity 都是独立窗口），故优先在进程内直接启动。
        if (startProfileInProcess(userId)) {
            // 启动入口没有回执：超时未等到容器页就换下一个入口，都失败才退回 scheme
            android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
            handler.postDelayed(() -> {
                if (profileOpenExpectAt == 0 || !userId.equals(lastProfileUserId)) {
                    return;
                }
                if (startProfileEventInProcess(userId)) {
                    handler.postDelayed(() -> {
                        if (profileOpenExpectAt != 0 && userId.equals(lastProfileUserId)) {
                            startProfileScheme(context, userId);
                        }
                    }, 900);
                    return;
                }
                startProfileScheme(context, userId);
            }, 800);
            return;
        }
        startProfileScheme(context, userId);
    }

    /** 走 scheme 跳好友主页，作为进程内启动失败时的退路 */
    private static boolean startProfileScheme(Context context, String userId) {
        try {
            context.startActivity(buildProfileSchemeIntent(userId));
            return true;
        } catch (Throwable th) {
            profileOpenExpectAt = 0;
            Log.err(TAG, "openFriendProfile fallback err#userId=" + userId, th);
            Log.record("打开好友主页失败#userId=" + userId);
            return false;
        }
    }

    private static String buildProfileUri(String userId) {
        return "alipays://platformapi/startApp"
                + "?appId=" + PROFILE_APP_ID
                + "&pageName=profilePage"
                + "&userId=" + userId;
    }

    /** 走 scheme 的跳转 intent，作为进程内 startApp 失败时的退路 */
    private static Intent buildProfileSchemeIntent(String userId) {
        Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(buildProfileUri(userId)));
        // NEW_TASK + 调用方上下文：支付宝此刻已经在前台，这个 flags 只会复用现有任务
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return it;
    }

    /**
     * 在支付宝进程内直接启动好友主页小程序，返回是否成功发起。
     * <p>
     * 签名是五参数 {@code startApp(from, appId, Bundle params, Bundle extra, activity)}，
     * 启动参数全在第三个 Bundle 里；当成 JSON 字符串传会打开不相干的页面。
     */
    private static boolean startProfileInProcess(String userId) {
        return invokeStartMethod("startApp", userId);
    }


    /** 备选入口：scheme 路径最后拉起容器的是 startAppEvent，签名与参数同上 */
    private static boolean startProfileEventInProcess(String userId) {
        return invokeStartMethod("startAppEvent", userId);
    }

    /**
     * 反射调用框架启动入口。只认「五参数 + 第 2 个是 String(appId) + 第 3 个是 Bundle」的重载：
     * 同名重载很多，只按名字匹配会打错。用 {@code invoke} 而非 {@code XHelpers.callMethod}，
     * 参数为 null 时也能按声明类型匹配。
     */
    private static boolean invokeStartMethod(String methodName, String userId) {
        try {
            Object microApp = getMicroApplicationContext();
            if (microApp == null) {
                return false;
            }
            android.os.Bundle params = buildProfileStartBundle(userId);
            for (Class<?> clazz = microApp.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
                for (java.lang.reflect.Method method : clazz.getDeclaredMethods()) {
                    if (!methodName.equals(method.getName()) || method.getParameterCount() != 5) {
                        continue;
                    }
                    Class<?>[] types = method.getParameterTypes();
                    if (types[2] != android.os.Bundle.class || !types[1].isAssignableFrom(String.class)) {
                        continue;
                    }
                    try {
                        method.setAccessible(true);
                        method.invoke(microApp, null, PROFILE_APP_ID, params, null, null);
                        return true;
                    } catch (Throwable th) {
                        Log.err(TAG, methodName + " invoke err#userId=" + userId, th);
                        return false;
                    }
                }
            }
            Log.i(TAG, "no usable " + methodName + " method on " + microApp.getClass().getName());
            return false;
        } catch (Throwable th) {
            Log.err(TAG, "invokeStartMethod err#" + methodName, th);
            return false;
        }
    }

    /** 好友主页的启动参数，key 与 scheme 路径里的 Bundle 一致 */
    private static android.os.Bundle buildProfileStartBundle(String userId) {
        android.os.Bundle params = new android.os.Bundle();
        params.putString("appId", PROFILE_APP_ID);
        params.putString("pageName", "profilePage");
        params.putString("userId", userId);
        params.putBoolean("recordGestureTime", true);
        params.putBoolean("startFromExternal", false);
        params.putString("ap_framework_sceneId", PROFILE_APP_ID);
        params.putString("ap_framework_scheme", buildProfileUri(userId));
        params.putString("bizLogParam",
                "{\"coldStartup\":false,\"fromScheme\":true,\"showLoginAndGesture\":false}");
        return params;
    }

    /**
     * 接管好友页容器：记下当前实例，并把上一次的好友页关掉。
     * <p>
     * 不关的话多个 {@code CSGAPushActivity} 会叠在同一 task 里，从第二个好友页返回会回到上一个好友。
     */
    private static void handleProfileContainer(Activity activity) {
        if (!isFriendProfileContainer(activity)) {
            return;
        }
        Activity last = lastProfileActivity.get();
        if (last != null && last != activity && !last.isFinishing() && !last.isDestroyed()) {
            last.finish();
        }
        lastProfileActivity = new WeakReference<>(activity);
    }

    /**
     * 判断容器页是否是好友主页：intent 里带好友主页小程序参数，或者是本次跳转后紧接着创建的容器。
     */
    private static boolean isFriendProfileContainer(Activity activity) {
        boolean expect = profileOpenExpectAt > 0
                && System.currentTimeMillis() - profileOpenExpectAt < PROFILE_CONTAINER_EXPECT_WINDOW;
        if (expect) {
            profileOpenExpectAt = 0;
        }
        boolean matched = false;
        try {
            Intent intent = activity.getIntent();
            if (intent != null) {
                String raw = intent.toString() + " " + intent.getDataString();
                matched = raw.contains(PROFILE_APP_ID) || raw.contains("profilePage");
            }
        } catch (Throwable ignored) {
        }
        return matched || expect;
    }

    /**
     * 消费「待打开好友」标记：模块 App 点击好友行时先落盘再拉起支付宝，宿主冷启动后
     * 一进 {@code LauncherActivity.onResume} 就能直接跳主页，省掉「先停在首页」的闪烁。
     * <p>标记只消费一次，超过 {@link #PENDING_PROFILE_TTL} 视为过期。
     */
    private static void checkPendingProfile(Context context) {
        // 节流：onResume 与 onWindowFocusChanged 频繁触发，只按间隔做一次磁盘检查；标记 TTL 20s。
        // 低端机的 Android/media stat 更慢，间隔再放宽一点，最多让跳转晚 1.5 秒。
        long now = System.currentTimeMillis();
        long interval = DevicePerf.isLowEnd(context)
                ? PENDING_PROFILE_CHECK_INTERVAL_MS * 3 : PENDING_PROFILE_CHECK_INTERVAL_MS;
        if (now - pendingProfileLastCheckAt < interval) {
            return;
        }
        pendingProfileLastCheckAt = now;
        try {
            java.io.File file = new java.io.File(FileUtil.MAIN_DIRECTORY_FILE, PENDING_PROFILE_FILE);
            if (!file.exists()) {
                return;
            }
            String text = FileUtil.readFromFile(file);
            // 先删再跳：即使下面跳转抛异常也不会反复触发
            file.delete();
            if (StringUtil.isEmpty(text)) {
                return;
            }
            String[] parts = text.trim().split("\\s+");
            String userId = parts[0];
            long ts = 0;
            if (parts.length > 1) {
                try {
                    ts = Long.parseLong(parts[1]);
                } catch (NumberFormatException ignored) {
                }
            }
            if (ts > 0 && System.currentTimeMillis() - ts > PENDING_PROFILE_TTL) {
                return;
            }
            openFriendProfile(context, userId);
        } catch (Throwable th) {
            Log.err(TAG, "checkPendingProfile err:", th);
        }
    }

    // 滑块验证hook注册
    private void initSimplePageManager() {
        if (shouldEnableSimplePageManager()) {
            enableWindowMonitoring(classLoader);
            addHandler("com.alipay.mobile.nebulax.xriver.activity.XRiverActivity", new Captcha1Handler());
            addHandler("com.eg.android.AlipayGphone.AlipayLogin", new Captcha2Handler());
        }
    }

    /** @return 支付宝版本低于等于 10.6.58.99999 时需启用 SimplePageManager */
    private boolean shouldEnableSimplePageManager() {
        if (alipayVersion.toString().isEmpty()) {
            return false;
        }

        AlipayVersion maxSupported = new AlipayVersion(LEGACY_SLIDER_MAX_VERSION);
        if (alipayVersion.compareTo(maxSupported) > 0) {
            // 只有在不支持时才打印警告
            Log.record("目标应用版本[" + alipayVersion.getVersionString() + "]高于[" + LEGACY_SLIDER_MAX_VERSION + "]改用拼图/RDS 验证链路");
            return false;
        }

        return true;
    }

    /**
     * @return 支付宝版本低于等于 10.6.58.99999 时走旧版滑动手势；否则走拼图/RDS 验证链路
     */
    private boolean isLegacySliderVersion() {
        if (alipayVersion == null || alipayVersion.toString().isEmpty()) {
            return false;
        }
        return alipayVersion.compareTo(new AlipayVersion(LEGACY_SLIDER_MAX_VERSION)) <= 0;
    }

    /**
     * 安装验证类与账号限制相关 Hook。
     * <p>旧版本（≤10.6.58.99999）沿用项目原有的 SimplePageManager + MotionEvent 滑动手势；
     * 新版本走拼图/RDS 验证链路，命中后阻断原流程并直接返回结果。
     * <p>拼图链路的每个回调都会实时检查开关，所以这里始终安装，
     * 避免用户在进程启动后才打开开关时必须重启支付宝才生效。
     */
    private void installFeatureHooks() {
        try {
            if (isLegacySliderVersion()) {
                // 旧版本沿用项目原有的滑动手势，受「自动处理滑动/拼图验证」开关控制
                if (FeatureFlagStore.isSlideCaptchaEnabled()) {
                    initSimplePageManager();
                }
            } else {
                // 新版拼图 Hook 的每个回调都会实时检查开关，这里始终安装，
                // 避免开关在进程启动之后才打开时必须重启支付宝才生效
                PuzzleCaptchaHook.install(classLoader);
                // 部分验证以 XRiverActivity 页面形式弹出（H5 滑动/拼图），不经过 RDS Dialog Hook，
                // 这里同时注册页面处理器作为补充
                registerPageCaptchaHandler();
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#安装滑动/拼图验证 Hook", t);
        }
        try {
            // 自动切号也需要保护本地登录账号记录，否则超过 5 个会被账号管理页清理
            if (FeatureFlagStore.isAccountListProtected()) {
                AccountLimitHook.install(classLoader);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#安装账号限制 Hook", t);
        }
    }

    /**
     * 注册 XRiver 页面的验证码处理器：高版本先用拼图方案（截图+缺口识别+拖动）自动过验证，
     * 处理期间先让路，避免“滑动到底”把拼图拖坏；拼图失败后自动回调本地滑动逻辑。
     */
    private void registerPageCaptchaHandler() {
        try {
            enableWindowMonitoring(classLoader);
            final Captcha1Handler legacy = new Captcha1Handler();
            addHandler("com.alipay.mobile.nebulax.xriver.activity.XRiverActivity",
                    (activity, root) -> {
                        if (!FeatureFlagStore.isSlideCaptchaEnabled()) {
                            return false;
                        }
                        if (PuzzleCaptchaSolver.isHandling()) {
                            Log.i(TAG, "XRiver 拼图自动验证进行中，暂缓本地滑动");
                            return true;
                        }
                        return legacy.handleActivity(activity, root);
                    });
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#注册页面验证处理器失败", t);
        }
    }

    // ----------------------------------------------------------------
    // 宿主前后台询问的回答
    // ----------------------------------------------------------------

    /** 是否已提示过"如实回答"（该事件会反复出现，只留一次痕） */
    private static volatile boolean honestAnswerLogged;
    /** 是否已提示过"取真实状态失败"（失败原因通常固定，避免刷屏） */
    private static volatile boolean originalCallFailedLogged;

    /**
     * 回答宿主的 {@code isInBackground()}：默认仍按原行为谎报 false（"不在后台"），
     * 只有当宿主**真的**在后台、且询问方是风控/滑块链路时如实回答 true
     * ——否则宿主会在后台尝试展示滑块界面，界面出不来、验证流程一直等用户滑动，切回支付宝即卡死。
     */
    private static boolean answerInBackgroundQuestion(XC_MethodHook.MethodHookParam param) {
        Boolean reallyInBackground = originalBoolean(param, "isInBackground");
        if (reallyInBackground != null && reallyInBackground && isRiskControlCaller()) {
            noteHonestAnswerForRiskControl();
            return true;
        }
        return false;
    }

    /**
     * 回答宿主的 {@code isAtFrontDesk()}：默认仍按原行为谎报 true（"在前台"），
     * 只有当宿主**真的**不在前台、且询问方是风控/滑块链路时如实回答 false。
     */
    private static boolean answerAtFrontDeskQuestion(XC_MethodHook.MethodHookParam param) {
        Boolean atFrontDesk = originalBoolean(param, "isAtFrontDesk");
        if (atFrontDesk != null && !atFrontDesk && isRiskControlCaller()) {
            noteHonestAnswerForRiskControl();
            return false;
        }
        return true;
    }

    /**
     * 调用原方法取真实返回值。
     *
     * @return 真值；取不到（异常 / 非布尔）时返回 null，调用方按原行为谎报
     */
    private static Boolean originalBoolean(XC_MethodHook.MethodHookParam param, String what) {
        try {
            Object result = param.callOriginal();
            return result instanceof Boolean ? (Boolean) result : null;
        } catch (Throwable t) {
            if (!originalCallFailedLogged) {
                originalCallFailedLogged = true;
                Log.err(TAG, "取 " + what + " 真实前后台状态失败，继续按原行为谎报:", t);
            }
            return null;
        }
    }

    /**
     * 询问方是否来自风控/滑块链路（{@code com.alipay.rdssecuritysdk} 等）。
     * <p>只在**真实后台**时才会走到这里，因此不影响前台热路径；只看最上面若干帧，够用且便宜。
     */
    private static boolean isRiskControlCaller() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        int limit = Math.min(stack.length, 12);
        for (int i = 3; i < limit; i++) {
            String className = stack[i].getClassName();
            if (className.startsWith("com.alipay.rdssecuritysdk")
                    || className.contains("captcha") || className.contains("Captcha")) {
                return true;
            }
        }
        return false;
    }

    private static void noteHonestAnswerForRiskControl() {
        if (honestAnswerLogged) {
            return;
        }
        honestAnswerLogged = true;
        // 运行事件（非成功记录），写入运行日志便于核对；运行日志受「查看运行日志」开关控制
        Log.i("风控/滑块链路在后台询问前后台状态：已如实回答，避免在后台创建滑块界面（界面出不来、切回支付宝卡死）");
    }
}
