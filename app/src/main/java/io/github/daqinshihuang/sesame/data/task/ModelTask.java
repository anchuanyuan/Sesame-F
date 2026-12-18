package io.github.daqinshihuang.sesame.data.task;

import static io.github.daqinshihuang.sesame.model.normal.base.BaseModel.taskRpcRequest;

import io.github.daqinshihuang.sesame.util.FileUtil;
import io.github.daqinshihuang.sesame.util.Status;
import io.github.daqinshihuang.sesame.util.idMap.UserIdMap;
import lombok.Getter;
import io.github.daqinshihuang.sesame.data.Model;
import io.github.daqinshihuang.sesame.data.ModelFields;
import io.github.daqinshihuang.sesame.data.ModelGroup;
import io.github.daqinshihuang.sesame.data.ModelType;
import io.github.daqinshihuang.sesame.model.normal.base.BaseModel;
import io.github.daqinshihuang.sesame.model.task.friend.FriendOperationBus;
import io.github.daqinshihuang.sesame.rpc.RpcStats;
import io.github.daqinshihuang.sesame.util.Log;
import io.github.daqinshihuang.sesame.util.NotificationUtil;
import io.github.daqinshihuang.sesame.util.RunGeneration;
import io.github.daqinshihuang.sesame.util.StringUtil;
import io.github.daqinshihuang.sesame.util.TaskCancelledException;
import io.github.daqinshihuang.sesame.util.TimeUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class ModelTask extends Model {

    /**
     * 正在运行的模型任务：模型实例 → 本次运行记录。
     * <p>key 是模型实例（同一实例的下一代会复用同一个 key），value 记录代际号与线程。
     */
    private static final Map<ModelTask, TaskRun> MAIN_TASK_MAP = new ConcurrentHashMap<>();

    /** 一次模型运行的记录 */
    private static final class TaskRun {

        /** 本次运行的代际号 */
        final long generation;
        /** 真正跑起来的线程；线程池异步提交，起来之前为 null */
        volatile Thread thread;
        /** 线程是否已经起来过（起来过又退出才算结束） */
        volatile boolean started;

        TaskRun(long generation) {
            this.generation = generation;
        }
    }

    /** 本模型的代际编号：stopTask 递增，旧代在下一个检查点作废退出，无需 join 阻塞调用方 */
    private volatile long generation = 0;

    /**
     * 起跑前登记的运行记录：{@link #startTask} 同步写入，线程真正开始时回填线程。
     * <p>必须与「线程开始」解耦：线程池是异步的，若等到线程真正跑起来才登记，
     * 登记与「本轮是否已结束」的判断之间会有空窗，调度器可能误判任务已全部结束。
     */
    private volatile TaskRun startRun;

    /** 执行槽（只限本实例；重载后是新对象，跨实例靠代际令牌在检查点退出）：抢不到即放弃，不用实例锁 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    /** 本轮最后一次有日志活动的时刻：看门狗据此判断模块是否静默卡死 */
    private volatile long lastActivityAt = 0L;

    private static final int MODEL_COUNT = Math.max(getModelArray().length, 1);

    /**
     * 是否正在「派发一轮任务」。
     * <p>一轮任务里模型是逐个起跑的（异步模型之间有短暂派发间隔），
     * 前一个模型刚结束、后一个还没起跑的那一小段时间里，线程表也是空的。
     * 若只看线程表，切号会在这段空窗里误判「本轮已跑完」，
     * 于是把后面还没跑的模型连同这一轮一起丢掉，账号就只剩零星几个模型在跑。
     * 派发期间一律视为「本轮未完成」。
     * <p>用计数而不是布尔量：手动执行分组与定时轮次可能重叠，
     * 布尔量会被先结束的那一轮置回 false，导致提前放行。
     */
    private static final java.util.concurrent.atomic.AtomicInteger roundDispatching =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 保留少量核心线程；空闲核心线程同样超时回收，避免常驻数十条线程。 */
    private static final int CORE_THREAD_COUNT = Math.min(MODEL_COUNT,
            Math.max(2, Runtime.getRuntime().availableProcessors()));

    /** 异步模型提交间隔：保留基础限流，不再每轮固定空转约 25 秒。 */
    private static final long DISPATCH_INTERVAL_MS = 150L;

    /**
     * 主任务线程池：上限为模型数，饱和后回退到调用线程执行。
     * <p>SynchronousQueue 不排队，故不存在「撤销已提交但尚未开始的那一轮」这种操作。
     */
    private static final ThreadPoolExecutor MAIN_THREAD_POOL = new ThreadPoolExecutor(
            CORE_THREAD_COUNT, MODEL_COUNT, 30L, TimeUnit.SECONDS, new SynchronousQueue<>(),
            new ThreadPoolExecutor.CallerRunsPolicy());

    static {
        MAIN_THREAD_POOL.allowCoreThreadTimeOut(true);
        startSilenceWatchdog();
    }

    /** 静默看门狗阈值：模块这段时间没有任何 RPC/活动即判定卡死并 interrupt */
    private static final long SILENCE_TIMEOUT_MS = 6 * 60_000L;
    /** 静默告警阈值：超过一半阈值就先记一条，便于观察看门狗确实在工作 */
    private static final long SILENCE_WARN_MS = 3 * 60_000L;
    /** 看门狗扫描间隔 */
    private static final long WATCHDOG_SCAN_INTERVAL_MS = 60_000L;
    /** 正在运行的模型 → 最近活动时刻；看门狗据此判断静默 */
    private static final Map<ModelTask, Long> ACTIVE_TASKS = new ConcurrentHashMap<>();

    /** 上一次看门狗扫描时刻：用于识别「扫描间隔远大于设定值」= 进程期间被系统冻结 */
    private static volatile long lastWatchdogScanAt = 0L;

    /** 任务线程每次 RPC 完成时刷新活动时刻；由 RpcStats.onRpc 调用。
     *  <p>必须判空：RPC 可能由模块的子线程发起（游戏上报、好友操作等），这些线程没有绑定
     *  {@link #CURRENT_TASK}。直接 computeIfPresent(null, …) 会抛 NPE，并从 RpcStats.onRpc
     *  的 finally 冒出去覆盖 RPC 的正常返回值，把「请求成功」变成异常。 */
    public static void touchActivity() {
        ModelTask task = CURRENT_TASK.get();
        if (task == null) {
            return;
        }
        ACTIVE_TASKS.computeIfPresent(task, (k, v) -> System.currentTimeMillis());
    }

    private static final ThreadLocal<ModelTask> CURRENT_TASK = new ThreadLocal<>();

    private static ModelTask currentTask() {
        return CURRENT_TASK.get();
    }

    /**
     * 静默看门狗守护线程：某个模块「执行开始」后长时间无任何 RPC 活动（典型：宿主链路挂起、
     * 网络恢复流程静默循环），interrupt 让它走代际退出，避免占住执行槽导致整轮调度停摆。
     */
    private static void startSilenceWatchdog() {
        Thread watchdog = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(WATCHDOG_SCAN_INTERVAL_MS);
                    long now = System.currentTimeMillis();
                    // 扫描间隔本该约等于 WATCHDOG_SCAN_INTERVAL_MS。若远大于它，说明本线程
                    // 在两次扫描之间被系统挂起了——Android/ColorOS 把后台进程整体冻结在内核
                    // do_freezer_trap 里，任务线程与看门狗一起停摆，外部看到的就是「执行到一半
                    // 没有任何日志，几十分钟后又自己动了」。这种停摆代码层无法自救，必须让用户
                    // 知道去改系统设置，否则永远会以为是模块卡死。
                    long previousScan = lastWatchdogScanAt;
                    lastWatchdogScanAt = now;
                    if (previousScan > 0) {
                        long scanGap = now - previousScan;
                        if (scanGap > WATCHDOG_SCAN_INTERVAL_MS * 2) {
                            Log.record("🧊后台冻结#进程被系统挂起约" + (scanGap / 60_000L)
                                    + "分钟，期间任务全部暂停。请把支付宝设为「允许后台活动/无限制」，"
                                    + "或在任务执行期间保持亮屏");
                        }
                    }
                    if (!ACTIVE_TASKS.isEmpty()) {
                        Log.i("SilenceWatchdog", "扫描活跃任务 " + ACTIVE_TASKS.size() + " 个");
                    }
                    for (Map.Entry<ModelTask, Long> e : ACTIVE_TASKS.entrySet()) {
                        ModelTask task = e.getKey();
                        long silent = now - e.getValue();
                        if (silent > SILENCE_WARN_MS && silent <= SILENCE_TIMEOUT_MS) {
                            Log.i("SilenceWatchdog", task.getName() + " 已静默 " + (silent / 60_000L)
                                    + " 分钟（" + (SILENCE_TIMEOUT_MS / 60_000L) + " 分钟强制中断）");
                        }
                        if (silent > SILENCE_TIMEOUT_MS) {
                            Log.record("⏱看门狗：" + task.getName() + "已静默 "
                                    + (silent / 60_000L) + " 分钟，强制中断本轮");
                            Thread t = task.startRun == null ? null : task.startRun.thread;
                            if (t != null) {
                                t.interrupt();
                            }
                            // 只打断一次：该任务退出后会在 finally 里移除登记
                            ACTIVE_TASKS.remove(task);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Throwable t) {
                    Log.printStackTrace("SilenceWatchdog", t);
                }
            }
        }, "Sesame-SilenceWatchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private final Map<String, ChildModelTask> childTaskMap = new ConcurrentHashMap<>();

    private ChildTaskExecutor childTaskExecutor;

    @Getter
    private final Runnable mainRunnable = new Runnable() {

        private final ModelTask task = ModelTask.this;

        @Override
        public void run() {
            // 执行槽已由 startTask 抢住；此处只取快照，stopTask 递增后本代作废
            TaskRun run = task.startRun;
            long myGen = run == null ? task.generation : run.generation;
            run.thread = Thread.currentThread();
            run.started = true;
            // 绑定本代令牌：本线程的 sleep / RPC 入口据此感知作废
            RunGeneration prevGen = RunGeneration.bind(myGen, () -> task.generation);
            // 绑定本线程的账号简称：切号后全局简称会变成新账号，
            // 这里固定成本线程所属账号，避免旧账号的收尾日志被算到新账号头上
            Log.bindThreadAccountLabel(Log.getAccountLabel());
            // 静音计数分层：记下上层残留，本轮只统计自己这段
            int droppedPrev = Log.takeDroppedStaleLogCount();
            // 与执行槽配对：只有真正拿到槽的线程才计入 runningCount；同时驱动状态栏显示当前在跑的模块
            NotificationUtil.trackTaskStart(task.getName());
            ModelGroup group = task.getGroup();
            String prevModule = Log.beginModule(group == null ? null : group.getCode());
            Log.record("执行开始-" + task.getName());
            Log.startModuleLogCount();
            Log.resetUnresolved();
            long startAt = System.currentTimeMillis();
            task.lastActivityAt = startAt;
            // 登记到静默看门狗：线程 → 本任务，RPC 完成时刷新活动时刻
            CURRENT_TASK.set(task);
            ACTIVE_TASKS.put(task, startAt);
            // 耗时埋点：开启本模块 RPC 统计会话（仅计数，不影响请求行为）
            RpcStats.Session rpcSession = RpcStats.begin(task.getName());
            try {
                task.run();
            } catch (TaskCancelledException e) {
                // 作废/限停的原因各不相同（换号、重载、服务端限流、要求验证），原样带出来便于排障
                Log.record(task.getName() + "⏹" + e.getMessage() + "，本轮提前结束");
            } catch (Throwable e) {
                // 未知错误（含 Error）也只结束本模型本轮，绝不能把错误抛出线程导致后续收尾失真
                Log.printStackTrace(e);
            } finally {
                // 注销看门狗登记：无论正常结束、异常还是被看门狗中断
                if (CURRENT_TASK.get() == task) {
                    CURRENT_TASK.remove();
                }
                ACTIVE_TASKS.remove(task);
                // 作废期间被静音的错误日志条数一并报告，避免真故障无声丢失
                int dropped = Log.takeDroppedStaleLogCount();
                if (dropped > 0) {
                    Log.record(task.getName() + "⏹代际已作废，其间静音错误日志 " + dropped + " 条");
                }
                Log.restoreDroppedStaleLogCount(droppedPrev);
                // 还原而非清空：isSync 会在同一线程嵌套起跑，清掉会抹掉外层令牌
                RunGeneration.restore(prevGen);
                // 模块收尾汇总：按「是否还有未处理任务」与「本轮是否有动作」给状态
                Log.moduleSummary(task.getName()
                        + (Log.isUnresolved() ? "⏳仍有待完成或待领取任务"
                        : (Log.stopModuleLogCount() == 0 ? "✅本轮无操作" : "✅本轮完成")));
                Log.record("执行结束-" + task.getName() + "，耗时" + formatCost(System.currentTimeMillis() - startAt));
                // 耗时埋点：调试日志开启时输出本模块 RPC 次数/累计耗时，供后续优化定位慢模块
                if (Boolean.TRUE.equals(io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableDebugLog())) {
                    Log.record("⏱" + task.getName() + "：RPC " + rpcSession.count + "次，累计"
                            + formatCost(rpcSession.costMs)
                            + (rpcSession.count > 0 ? "，均" + (rpcSession.costMs / rpcSession.count) + "ms" : ""));
                }
                RpcStats.end(rpcSession);
                Log.endModule(prevModule);
                // 身份化移除：只删本代登记的那条，避免旧代收尾误删新一代条目
                MAIN_TASK_MAP.remove(task, run);
                task.running.set(false);
                NotificationUtil.trackTaskEnd(task.getName());
                // 云备份：本轮任务全部跑完后自动补一次备份（内部会再等 90 秒确认真的空闲）
                io.github.daqinshihuang.sesame.hook.ApplicationHook.scheduleCloudBackupAfterTasks();
                Log.unbindThreadAccountLabel();
            }
        }

    };

    /**
     * 把毫秒耗时格式化成「分秒」，比裸毫秒直观看得懂：
     * 不足 1 分钟按 0.1 秒精度显示（如 {@code 3.4秒}），满 1 分钟显示 {@code 2分15秒}。
     */
    static String formatCost(long millis) {
        long tenths = Math.max(0L, millis) / 100L;
        long seconds = tenths / 10L;
        long decimal = tenths % 10L;
        if (seconds < 60L) {
            return decimal == 0L ? seconds + "秒" : seconds + "." + decimal + "秒";
        }
        return (seconds / 60L) + "分" + (seconds % 60L) + "秒";
    }

    public ModelTask() {
    }

    @Override
    public final void prepare() {
        childTaskExecutor = newTimedTaskExecutor();
    }

    public String getId() {
        return toString();
    }

    public ModelType getType() {
        return ModelType.TASK;
    }

    public abstract String getName();

    public abstract ModelFields getFields();

    public abstract Boolean check();

    public Boolean isSync() {
        return false;
    }

    public abstract void run();

    public Boolean hasChildTask(String childId) {
        return childTaskMap.containsKey(childId);
    }

    public ChildModelTask getChildTask(String childId) {
        return childTaskMap.get(childId);
    }

    public Boolean addChildTask(ChildModelTask childTask) {
        String childId = childTask.getId();
        childTask.modelTask = this;
        // 执行器可能被 stopTask 清空过（clearAllChildTask 会关掉线程池），
        // 此时重新建一个，否则子任务永远提交不进去（表现为「定时任务再也不执行」）
        ChildTaskExecutor executor = childTaskExecutor;
        if (executor == null || !executor.isUsable()) {
            executor = newTimedTaskExecutor();
            childTaskExecutor = executor;
        }
        // 提交放锁外：池满时 CallerRunsPolicy 会让提交线程就地跑完整段子任务，放进 compute 会卡住整桶
        if (!executor.addChildTask(childTask)) {
            return false;
        }
        ChildModelTask oldTask = childTaskMap.put(childId, childTask);
        if (oldTask != null) {
            oldTask.cancel();
        }
        return true;
    }

    public void removeChildTask(String childId) {
        ChildModelTask removed = childTaskMap.remove(childId);
        if (removed != null) {
            ChildTaskExecutor executor = childTaskExecutor;
            if (executor != null) {
                // 通知执行器放锁外，别在 CHM 桶锁内调用可能阻塞的代码
                executor.removeChildTask(removed);
            }
        }
    }

    /**
     * 临时放开指定子任务组的并发上限，windowMs 后自动恢复常态上限。
     * 用于蹲点抢点集中触发时，避免子任务池排队导致「发现成熟球 → 发出收取请求」的延迟被竞品抢先。
     */
    public void boostChildConcurrency(String group, int boostThreads, long windowMs) {
        ChildTaskExecutor executor = childTaskExecutor;
        if (executor instanceof SystemChildTaskExecutor) {
            ((SystemChildTaskExecutor) executor).boostGroupConcurrency(group, boostThreads, windowMs);
        }
    }

    /**
     * 子任务自己收尾时调用：按实例移除，避免同名的新子任务被误删。
     * <p>同名顶替是常态（同一 id 每轮都会重新登记），旧任务收尾时若按 id 直接删，
     * 会把新任务从表里摘掉 —— 新任务就不再被 {@link #isAllTaskFinished()} 计入，
     * 切号时它可能还在跑，表现为「两个账号同时处理同一个任务」。
     */
    public void removeChildTask(ChildModelTask childTask) {
        if (childTask == null) {
            return;
        }
        // 只有表里登记的就是这一个实例时才移除
        childTaskMap.remove(childTask.getId(), childTask);
    }

    public Integer countChildTask() {
        return childTaskMap.size();
    }

    public Boolean startTask() {
        return startTask(false);
    }

    /** 本模型当前是否有一轮正在执行。 */
    public boolean isRunning() {
        return running.get();
    }

    private boolean waitForIdle(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (running.get() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return !running.get();
    }

    /**
     * 启动一轮。不加 {@code synchronized}：互斥由 {@code running} 执行槽（CAS）保证，被挡住的只是执行
     * 线程自己，不像实例锁那样把整轮时间压给 {@link #stopTask()} 的调用方（宿主 onDestroy 在主线程）。
     * <p>抢槽在本方法内完成，故返回值如实反映「是否真的开始跑」：抢不到返回 false。
     */
    public Boolean startTask(Boolean force) {
        if (force) {
            stopTask();
            if (!waitForIdle(3000L)) {
                Log.record(getName() + "⏭上一代仍在收尾，强制执行没能接管");
            }
        }
        try {
            if (!isEnable() || !check()) {
                return false;
            }
        } catch (Exception e) {
            Log.printStackTrace(e);
            return false;
        }
        if (!running.compareAndSet(false, true)) {
            Log.record(getName() + "⏭本实例上一代未退出，本轮跳过");
            return false;
        }
        // 同步登记：线程池是异步的，若等到线程真正跑起来才登记，
        // 「本轮是否已结束」会在这段空窗里误判为已结束（切号就会切在半路上）
        TaskRun run = new TaskRun(generation);
        startRun = run;
        MAIN_TASK_MAP.put(this, run);
        try {
            if (isSync()) {
                mainRunnable.run();
            } else {
                try {
                    MAIN_THREAD_POOL.execute(mainRunnable);
                } catch (Throwable t) {
                    // 没能提交就要归还槽，否则该模型再也起不来
                    running.set(false);
                    MAIN_TASK_MAP.remove(this, run);
                    throw t;
                }
            }
            return true;
        } catch (Exception e) {
            Log.printStackTrace(e);
            running.set(false);
            MAIN_TASK_MAP.remove(this, run);
            return false;
        }
    }

    public synchronized void stopTask() {
        // 递增代际：旧代在下一个检查点自行退出，无需 join 阻塞调用方。
        // 令牌只覆盖模型主线程；子任务线程未绑定，其取消仍依赖 cancel() 与 clearAllChildTask()
        generation++;
        for (ChildModelTask childModelTask : childTaskMap.values()) {
            try {
                childModelTask.cancel();
            } catch (Exception e) {
                Log.printStackTrace(e);
            }
        }
        if (childTaskExecutor != null) {
            childTaskExecutor.clearAllChildTask();
        }
        childTaskMap.clear();
        TaskRun run = startRun;
        Thread runningThread = run == null ? null : run.thread;
        if (runningThread != null) {
            try {
                runningThread.interrupt();
            } catch (Throwable ignored) {
            }
        }
        // 这里刻意**不**把本实例从 MAIN_TASK_MAP 里摘掉：
        // 递增代际只是「通知」，旧线程要到下一个检查点才真正退出，
        // 提前摘掉会让 isAllTaskFinished() 误判为「任务已全部结束」，
        // 切号就会在旧账号任务还在跑的时候切走 —— 表现就是两个账号同时在处理任务。
        // 真正退出时由线程自己 remove（按代际身份化移除）。
    }

    public static void startAllTask() {
        startAllTask(false);
    }

    public static void startAllTask(Boolean force) {
        // 整轮开始：推进好友操作总线的轮次序号（好友清理/单删/加好友据此做同轮会话互斥）
        FriendOperationBus.onRoundStart();
        // 整轮开始：清零本轮收取能量。单分组执行（startGroupTask）不算整轮，故不在此清零
        NotificationUtil.startRound();
        // 每轮开始重置受限/风控跳过态：上一轮检测到封禁或风控冷却，不影响下一轮重新尝试
        io.github.daqinshihuang.sesame.model.base.TaskCommon.resetRestrictions();
        // 自动触发备份配置文件
        if (!Status.hasFlagToday("Config::backup")) {
            FileUtil.backupConfigV2WithRolling(UserIdMap.getCurrentUid());
            Status.flagToday("Config::backup");
        }
        // 执行BaseModel中自定义执行请求
        taskRpcRequest();
        // 本轮开始：派发期间一律视为「本轮未完成」，直到最后一个模型起跑完
        roundDispatching.incrementAndGet();
        try {
            for (Model model : getModelArray()) {
                // 已停止就不再启动后续模型，否则 MAIN_TASK 会把整轮跑完
                if (RunGeneration.isStale()) {
                    Log.record("⏹已停止，本轮不再启动后续任务");
                    return;
                }
                if (model != null) {
                    if (ModelType.TASK == model.getType()) {
                        ModelTask task = (ModelTask) model;
                        // 逐模型兜底：某个模型启动时的未知异常（配置字段/钩子类缺失等）
                        // 只跳过它自己，不能让整轮派发中断、后面的模型全部不跑。
                        try {
                            if (task.startTask(force) && !task.isSync()) {
                                // 同步任务返回时已经跑完，不再追加等待；异步提交之间保留短暂限流
                                try {
                                    TimeUtil.sleep(DISPATCH_INTERVAL_MS);
                                } catch (TaskCancelledException e) {
                                    return;
                                }
                            }
                        } catch (Throwable t) {
                            Log.err("ModelTask", "启动失败:" + task.getName(), t);
                        }
                    }
                }
            }
        } finally {
            roundDispatching.decrementAndGet();
        }
    }

    /**
     * 只执行指定分组下的任务（{@code groupCode} 取 {@link ModelGroup#getCode()}）。
     * <p>配置页的"执行"按钮必须通过广播交给<strong>注入进程</strong>跑：模块 App 自己的进程没有
     * libxposed 类（{@code ApplicationHook}/{@code hook.Toast}/{@code NotificationUtil} 一碰就是
     * NoClassDefFoundError），而且那是个 UI 进程，把任务循环压在主线程上会直接卡死界面。
     *
     * @return 实际触发的任务数
     */
    public static int startGroupTask(String groupCode) {
        List<Model> targets = new ArrayList<>();
        for (Model model : getModelArray()) {
            if (model == null || ModelType.TASK != model.getType()) {
                continue;
            }
            ModelGroup group = model.getGroup();
            if (group == null || !groupCode.equals(group.getCode())) {
                continue;
            }
            targets.add(model);
        }
        if (targets.isEmpty()) {
            return 0;
        }
        // 手动执行分组也算新一轮：推进好友操作总线轮次序号，再起跑
        FriendOperationBus.onRoundStart();
        NotificationUtil.startRound();
        io.github.daqinshihuang.sesame.model.base.TaskCommon.resetRestrictions();
        int count = 0;
        for (Model model : targets) {
            try {
                if (((ModelTask) model).startTask(false)) {
                    count++;
                }
            } catch (Throwable t) {
                Log.err("ModelTask", "分组启动失败:" + model.getName(), t);
            }
        }
        return count;
    }

    public static void stopAllTask() {
        for (Model model : getModelArray()) {
            if (model != null) {
                try {
                    if (ModelType.TASK == model.getType()) {
                        ((ModelTask) model).stopTask();
                    }
                } catch (Exception e) {
                    Log.printStackTrace(e);
                }
            }
        }
    }

    /**
     * 当前是否有任务正在跑。
     * <p>
     * 跨账号执行要用它判断「中断前是不是有任务在跑」：
     * 有 → 切回原账号后要接着跑；没有 → 等下一轮再跑。
     * <p>
     * 派发中的也算「在跑」：一轮任务里模型是逐个起跑的（异步模型之间有短暂派发间隔），
     * 那段空窗里线程表是空的，只看线程表会误判成「没有任务在跑」。
     */
    public static boolean isAnyTaskRunning() {
        if (roundDispatching.get() > 0) {
            return true;
        }
        for (Map.Entry<ModelTask, TaskRun> entry : MAIN_TASK_MAP.entrySet()) {
            if (isStillRunning(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 本轮任务是否已全部结束（不含未来到点的定时子任务）。
     * <p>自动切号用它判断"当前账号跑完了没有"：模型线程都退出、且没有仍在等待触发的子任务，才允许切号。
     */
    public static boolean isAllTaskFinished() {
        // 正在派发新一轮：还有模型没起跑，此时线程表为空也不代表本轮跑完
        if (roundDispatching.get() > 0) {
            return false;
        }
        if (!MAIN_TASK_MAP.isEmpty()) {
            // 线程已死却还挂在表里（收尾异常）：按已结束处理，避免永久卡住切号
            for (Map.Entry<ModelTask, TaskRun> entry : MAIN_TASK_MAP.entrySet()) {
                if (isStillRunning(entry.getValue())) {
                    return false;
                }
            }
            // 逐条身份化移除，不能整表 clear：
            // 遍历与 clear 之间可能有新一轮把条目 put 进来，整表清空会把它误删，
            // 判定成「本轮已跑完」→ 切号切在半路 → 两个账号同时处理同一个任务。
            for (Map.Entry<ModelTask, TaskRun> entry : MAIN_TASK_MAP.entrySet()) {
                MAIN_TASK_MAP.remove(entry.getKey(), entry.getValue());
            }
        }
        long now = System.currentTimeMillis();
        for (Model model : getModelArray()) {
            if (model == null || ModelType.TASK != model.getType()) {
                continue;
            }
            ModelTask task = (ModelTask) model;
            for (ChildModelTask childTask : task.childTaskMap.values()) {
                if (childTask == null || Boolean.TRUE.equals(childTask.getIsCancel())) {
                    continue;
                }
                Long execTime = childTask.getExecTime();
                if (execTime == null || execTime <= 0 || execTime <= now) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 某次模型运行是否仍在进行。
     * <p>线程还没起来（线程池排队中）也算在进行中——那种情况很快就会起来。
     * 线程起来过又已经死掉、却没把自己从表里摘掉（收尾异常）算已结束，
     * 否则一次异常就能把切号永久卡死。
     */
    private static boolean isStillRunning(TaskRun run) {
        if (run == null) {
            return false;
        }
        Thread thread = run.thread;
        if (thread == null) {
            // 还没起来：要么正在排队，要么提交后立刻被取消
            return !run.started;
        }
        return thread.isAlive();
    }

    /**
     * 等待所有模型线程真正退出（最多等 {@code timeoutMillis}）。
     * <p>切号前必须调用：{@link #stopTask()} 只是递增代际通知旧线程退出，
     * 旧线程要到下一个检查点才真正结束。不等它退出会出现「旧账号的收尾动作」
     * 与「新账号的任务」重叠——表现就是两个账号同时在处理同一个任务。
     *
     * @return 是否在超时内全部退出
     */
    public static boolean waitForAllTaskStopped(long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (true) {
            boolean allStopped = true;
            for (Map.Entry<ModelTask, TaskRun> entry : MAIN_TASK_MAP.entrySet()) {
                if (isStillRunning(entry.getValue())) {
                    allStopped = false;
                    break;
                }
            }
            if (allStopped) {
                // 逐条身份化移除，避免把等待期间新登记的条目误删
                for (Map.Entry<ModelTask, TaskRun> entry : MAIN_TASK_MAP.entrySet()) {
                    MAIN_TASK_MAP.remove(entry.getKey(), entry.getValue());
                }
                return true;
            }
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private ChildTaskExecutor newTimedTaskExecutor() {
        ChildTaskExecutor childTaskExecutor;
        Integer timedTaskModel = BaseModel.getTimedTaskModel().getValue();
        if (timedTaskModel == BaseModel.TimedTaskModel.SYSTEM) {
            childTaskExecutor = new SystemChildTaskExecutor();
        } else if (timedTaskModel == BaseModel.TimedTaskModel.PROGRAM) {
            childTaskExecutor = new ProgramChildTaskExecutor();
        } else {
            throw new RuntimeException("not found childTaskExecutor");
        }
        return childTaskExecutor;
    }

    public static class ChildModelTask implements Runnable {

        @Getter
        private ModelTask modelTask;

        @Getter
        private final String id;

        @Getter
        private final String group;

        private final Runnable runnable;

        @Getter
        private final Long execTime;

        /** 创建时的账号简称：子任务线程用它把日志归到正确的账号下 */
        private final String accountLabel;

        private volatile CancelTask cancelTask;

        @Getter
        private volatile Boolean isCancel = false;

        public ChildModelTask() {
            this(null, null, () -> {
            }, 0L);
        }

        public ChildModelTask(String id) {
            this(id, null, () -> {
            }, 0L);
        }

        public ChildModelTask(String id, String group) {
            this(id, group, () -> {
            }, 0L);
        }

        protected ChildModelTask(String id, long execTime) {
            this(id, null, null, execTime);
        }

        /*protected ChildModelTask(String id, String group, Long time) {
            this(id, group, null, time);
        }*/

        public ChildModelTask(String id, Runnable runnable) {
            this(id, null, runnable, 0L);
        }

        public ChildModelTask(String id, String group, Runnable runnable) {
            this(id, group, runnable, 0L);
        }

        public ChildModelTask(String id, String group, Runnable runnable, Long execTime) {
            if (StringUtil.isEmpty(id)) {
                id = toString();
            }
            if (StringUtil.isEmpty(group)) {
                group = "DEFAULT";
            }
            if (runnable == null) {
                runnable = setRunnable();
            }
            this.id = id;
            this.group = group;
            this.runnable = runnable;
            this.execTime = execTime;
            /*
             * 记下创建时的账号简称：子任务在独立的线程池里跑，不会继承模型线程的绑定，
             * 切号后全局简称会变成新账号，旧账号遗留的子任务日志就会被算到新账号头上 ——
             * 看上去就是「两个账号在处理同一个任务」。
             */
            this.accountLabel = Log.getAccountLabel();
        }

        public Runnable setRunnable() {
            return null;
        }

        public final void run() {
            // 子任务线程继承所属模块：这些流程日志也带模块 tag（嵌套时恢复上层）
            ModelTask owner = modelTask;
            ModelGroup group = owner == null ? null : owner.getGroup();
            String prevModule = Log.beginModule(group == null ? null : group.getCode());
            // 绑定创建时的账号简称：切号后全局简称已变成新账号，
            // 不绑定的话旧账号的子任务日志会被算到新账号头上
            Log.bindThreadAccountLabel(accountLabel);
            try {
                runnable.run();
            } finally {
                Log.unbindThreadAccountLabel();
                Log.endModule(prevModule);
            }
        }

        protected void setCancelTask(CancelTask cancelTask) {
            this.cancelTask = cancelTask;
        }

        /**
         * 叠加一个取消动作，而不是覆盖已有的。
         * <p>子任务的取消往往需要同时做两件事（如：撤掉延迟投递 + 取消线程池里的 future），
         * 覆盖式赋值会丢掉前一个，导致切号后已投递的子任务仍会醒来执行。
         * <p>读-改-写必须原子：{@link #stopTask()} 取消子任务与执行器注册取消动作可能并发，
         * 非原子累积会丢掉其中一方（表现为切号后仍有旧账号的子任务在跑）。
         */
        protected void appendCancelTask(CancelTask extra) {
            synchronized (this) {
                CancelTask previous = cancelTask;
                cancelTask = () -> {
                    if (previous != null) {
                        previous.cancel();
                    }
                    extra.cancel();
                };
                /*
                 * 取消发生在注册之前时（cancel() 先于 appendCancelTask），
                 * 当时 cancelTask 为空，isCancel 没有置位，
                 * 延迟投递的 runnable 仍会醒来执行 —— 旧账号的子任务跑到新账号上。
                 * 这里补上：已经取消了就立刻把新登记的动作也执行掉。
                 */
                if (Boolean.TRUE.equals(isCancel)) {
                    try {
                        extra.cancel();
                    } catch (Exception e) {
                        Log.printStackTrace(e);
                    }
                }
            }
        }

        public final void cancel() {
            // isCancel 必须无条件置位：执行器靠它早退，
            // 没有 cancelTask 时也要标记，否则已投递的延迟子任务仍会醒来执行
            isCancel = true;
            CancelTask task = cancelTask;
            if (task != null) {
                try {
                    task.cancel();
                } catch (Exception e) {
                    Log.printStackTrace(e);
                }
            }
        }

    }

    public interface CancelTask {

        void cancel();

    }


    // ===== Sesame-F 融合补回（GR 能力，byff 未包含） =====
    public static boolean isAllTaskIdle() {
        return MAIN_TASK_MAP.isEmpty();
    }
}
