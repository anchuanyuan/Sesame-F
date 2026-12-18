package io.github.daqinshihuang.sesame.util;

import com.elvishew.xlog.LogLevel;
import com.elvishew.xlog.Logger;
import com.elvishew.xlog.XLog;
import com.elvishew.xlog.flattener.PatternFlattener;
import com.elvishew.xlog.printer.Printer;
import com.elvishew.xlog.printer.file.FilePrinter;
import com.elvishew.xlog.printer.file.backup.NeverBackupStrategy;
import com.elvishew.xlog.printer.file.clean.NeverCleanStrategy;
import com.elvishew.xlog.printer.file.naming.FileNameGenerator;

import java.io.File;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class Log {

    static {
        XLog.init(LogLevel.ALL);
    }

    public static final ThreadLocal<SimpleDateFormat> DATE_FORMAT_THREAD_LOCAL = new ThreadLocal<SimpleDateFormat>() {

        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        }

    };

    public static final ThreadLocal<SimpleDateFormat> DATE_TIME_FORMAT_THREAD_LOCAL = new ThreadLocal<SimpleDateFormat>() {

        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        }

    };

    public static final ThreadLocal<SimpleDateFormat> OTHER_DATE_TIME_FORMAT_THREAD_LOCAL = new ThreadLocal<SimpleDateFormat>() {

        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy.MM.dd HH:mm:ss", Locale.getDefault());
        }

    };

    /**
     * runtime 日志文件的共用打印机。
     * <p>5 个 tag（RUNTIME / FOREST / GOLDENBEANS / FARM / OTHER）共写同一个 runtime 文件，
     * 共用一组缓冲与后台 worker，避免多个 printer 同时写同一文件带来的行交错与线程浪费。
     */
    private static final Printer RUNTIME_FILE_PRINTER = new FilePrinter.Builder(FileUtil.LOG_DIRECTORY_FILE.getPath())
            .fileNameGenerator(new CustomDateFileNameGenerator("runtime"))
            .backupStrategy(new NeverBackupStrategy())
            .cleanStrategy(new NeverCleanStrategy())
            .flattener(new PatternFlattener("{d HH:mm:ss.SSS} {t}: {m}"))
            .build();

    /** 通用运行日志（不在模块上下文时使用），tag 为 RUNTIME */
    private static final Logger runtimeLogger = XLog.tag("RUNTIME").printers(RUNTIME_FILE_PRINTER).build();

    /**
     * 总记录：汇总各模块的结果型短句，技术过程、报文和堆栈不写入。
     * <p>延迟创建：每个 FilePrinter 都会建自己的后台线程并扫一次日志目录，宿主冷启动时
     * 一次性建 8 个打印机会明显拖慢首屏；只有真正写这一类日志时才按需创建。
     */
    private static volatile Logger totalLogger;

    private static Logger totalLogger() {
        Logger logger = totalLogger;
        if (logger == null) {
            synchronized (Log.class) {
                logger = totalLogger;
                if (logger == null) {
                    Printer printer = new FilePrinter.Builder(FileUtil.LOG_DIRECTORY_FILE.getPath())
                            .fileNameGenerator(new CustomDateFileNameGenerator("total"))
                            .backupStrategy(new NeverBackupStrategy())
                            .cleanStrategy(new NeverCleanStrategy())
                            .flattener(new PatternFlattener("{d HH:mm:ss.SSS} {t}: {m}"))
                            .build();
                    logger = XLog.tag("TOTAL").printers(printer).build();
                    totalLogger = logger;
                }
            }
        }
        return logger;
    }

    /** 仅好友等仍需独立文件的模块记录：module-<GROUP>.<segment>.log */
    private static final Map<String, Logger> MODULE_FILE_LOGGERS = new ConcurrentHashMap<>();
    private static final java.util.Set<String> SEPARATE_MODULE_TAGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "FRIEND"));

    private static Logger moduleLoggerOf(String moduleCode) {
        if (!SEPARATE_MODULE_TAGS.contains(moduleCode)) {
            return null;
        }
        Logger logger = MODULE_FILE_LOGGERS.get(moduleCode);
        if (logger == null) {
            Printer printer = new FilePrinter.Builder(FileUtil.LOG_DIRECTORY_FILE.getPath())
                    .fileNameGenerator(new CustomDateFileNameGenerator("module-" + moduleCode))
                    .backupStrategy(new NeverBackupStrategy())
                    .cleanStrategy(new NeverCleanStrategy())
                    .flattener(new PatternFlattener("{d HH:mm:ss.SSS} {m}"))
                    .build();
            logger = XLog.tag(moduleCode).printers(printer).build();
            Logger previous = MODULE_FILE_LOGGERS.putIfAbsent(moduleCode, logger);
            if (previous != null) {
                logger = previous;
            }
        }
        return logger;
    }

    private static void writeTotalLog(String msg) {
        if (io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.isModuleLogEnabled("TOTAL")) {
            totalLogger().i(msg);
        }
    }

    /** 运行过程中的结果型短句复制到总记录；独立模块同时复制到自己的分类文件。 */
    private static void writeExtraFiles(String s) {
        try {
            String msg = withUser(s);
            writeTotalLog(msg);
            String tag = MODULE_TAG.get();
            Logger moduleLogger = moduleLoggerOf(tag);
            if (moduleLogger != null
                    && io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.isModuleLogEnabled(tag)) {
                moduleLogger.i(msg);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 切号日志（Sesame-F 融合补回，供 switchLog 使用），tag 为 SWITCH */
    private static final Logger switchLogger = XLog.tag("SWITCH").printers(RUNTIME_FILE_PRINTER).build();

    /**
     * 当前线程所属模块（{@code ModelGroup.getCode()}，如 FOREST/FARM/…）。
     * <p>只决定流程日志在运行日志里的 tag：查看器的 tag 过滤条据此按模块切分流程。
     * 模块结果不经过这里，它们只写各自的分类文件。
     */
    private static final ThreadLocal<String> MODULE_TAG = new ThreadLocal<>();

    /** 按 tag 缓存的运行日志 logger：同一个文件、同一组缓冲，只是 tag 不同 */
    private static final Map<String, Logger> RUNTIME_TAG_LOGGERS = new ConcurrentHashMap<>();

    private static Logger runtimeLoggerOf(String tag) {
        if (StringUtil.isEmpty(tag)) {
            return runtimeLogger;
        }
        Logger logger = RUNTIME_TAG_LOGGERS.get(tag);
        if (logger == null) {
            logger = XLog.tag(tag).printers(RUNTIME_FILE_PRINTER).build();
            RUNTIME_TAG_LOGGERS.put(tag, logger);
        }
        return logger;
    }

    /**
     * 进入模块上下文：本线程后续的流程日志带上该模块 tag。
     *
     * @return 上一个 tag（可能为 null），收尾时原样传回 {@link #endModule} 以支持嵌套
     */
    public static String beginModule(String moduleTag) {
        String prev = MODULE_TAG.get();
        if (StringUtil.isEmpty(moduleTag)) {
            MODULE_TAG.remove();
        } else {
            MODULE_TAG.set(moduleTag);
        }
        return prev;
    }

    /** 恢复模块上下文；{@code prev} 为 null 表示退出最外层（回落到 RUNTIME tag） */
    public static void endModule(String prev) {
        if (StringUtil.isEmpty(prev)) {
            MODULE_TAG.remove();
        } else {
            MODULE_TAG.set(prev);
        }
    }

    /** 独立 App 进程关闭运行文件写入；支付宝宿主进程保持默认开启。 */
    private static volatile boolean runtimeFileLoggingEnabled = true;

    /**
     * 禁止当前进程写运行日志。模块自身 App 在 attachBaseContext 最早阶段调用，
     * 配置加载、状态探测等 UI 诊断不再伪装成模块运行记录；注入支付宝的进程不会调用。
     */
    public static void disableRuntimeFileLogging() {
        runtimeFileLoggingEnabled = false;
    }

    /** 技术 tag 前缀：Hook、接口层和类名过程播报不属于日常结果记录。 */
    private static final java.util.regex.Pattern TECH_TAG_PREFIX = java.util.regex.Pattern.compile(
            "^(\\[[^\\]]{0,16}\\])?[A-Za-z][A-Za-z0-9_$.]{1,32}(, |: |:|：| |[\\u4e00-\\u9fa5])");

    /** 总记录与模块分类只保留结果型短句，详细过程仍留在运行日志。 */
    public static boolean isRecordNoise(String s) {
        if (s == null || s.isEmpty()) {
            return true;
        }
        // 首字符非 '[' 且非英文字母时，TECH_TAG_PREFIX 正则必不命中，跳过正则，省去高频日志的正则开销
        char c0 = s.charAt(0);
        boolean maybeTech = c0 == '[' || (c0 >= 'A' && c0 <= 'Z') || (c0 >= 'a' && c0 <= 'z');
        if (s.length() > 400 || s.indexOf('\n') >= 0
                || (maybeTech && TECH_TAG_PREFIX.matcher(s).find())) {
            return true;
        }
        return s.contains("http://") || s.contains("https://") || s.contains("alipays://")
                || s.contains("-> {") || s.contains("响应=") || s.contains("返回 code=")
                || s.contains("error:") || s.contains("Error:")
                || s.contains("MtopUtil") || s.contains("MtopService")
                || s.contains("MtopTrace") || s.contains("HttpTrace") || s.contains("观察点")
                || s.contains("已挂载") || s.contains("dry-run") || s.contains("dry‑run")
                || s.contains("mk1") || s.contains("CaptchaDialogUtil") || s.contains("rdsCaptchaHandle")
                || s.contains("Hook") || s.contains("BinderProxy") || s.contains("间隔限制")
                || s.contains("设置定时唤醒") || s.contains("capture hooks")
                || s.contains("loadClass") || s.contains("ClassLoader") || s.contains("Registering handler")
                || s.contains("过滑块") || s.contains("{\"") || s.contains("| method:")
                || s.contains("rpc response") || s.contains("服务器时间") || s.contains("能量成熟时间")
                || s.contains("收取耗时") || s.contains("🔍探测") || s.contains("subjectAltNames")
                || s.contains("Content-Type:") || s.contains("Set-Cookie")
                || s.contains("查询进度") || s.contains("抽奖[第") || s.contains("保护罩查询")
                || s.contains("刷新进度[") || s.contains("广播") || s.contains("broadcast")
                || s.contains("Broadcast") || s.contains("intent:Intent") || s.contains("Intent {")
                || s.contains("Activity 显示") || s.contains("send active status")
                || s.contains("🔬") || s.contains("🕶️") || s.contains("🫥")
                || s.contains("注入脚本") || s.contains("注入页面") || s.contains("探针")
                || s.contains("点击回执") || s.contains("页面自检") || s.contains("🎯 上报任务")
                || s.contains("🎯 打开任务页") || s.contains("已开始计时")
                || s.contains("\tat ") || s.contains("at io.github.");
    }

    /** 只写运行日志，不复制到总记录或模块分类。 */
    private static void runtimeOnly(String s) {
        if (!runtimeFileLoggingEnabled
                || !Boolean.TRUE.equals(io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableViewRuntimeLog())) {
            return;
        }
        runtimeLoggerOf(MODULE_TAG.get()).i(withUser(s));
    }

    /** 写运行日志，并把非技术内容复制到总记录及独立模块分类。 */
    private static void runtimeWrite(String s) {
        if (!runtimeFileLoggingEnabled) {
            return;
        }
        runtimeOnly(s);
        if (!isRecordNoise(s)) {
            writeExtraFiles(s);
        }
    }

    /** 按需创建的分类日志打印器；键为文件名前缀（debug/forest/…） */
    private static final Map<String, Logger> CATEGORY_LOGGERS = new ConcurrentHashMap<>();

    /**
     * 分类日志打印器：首次真正写入时才创建。
     * <p>8 个分类各建一个 FilePrinter 会各起一条后台线程并各扫一次目录，
     * 全部放在类加载阶段会让宿主冷启动白付这份开销。
     */
    private static Logger categoryLogger(String name, String tag) {
        Logger logger = CATEGORY_LOGGERS.get(name);
        if (logger == null) {
            Printer printer = new FilePrinter.Builder(FileUtil.LOG_DIRECTORY_FILE.getPath())
                    .fileNameGenerator(new CustomDateFileNameGenerator(name))
                    .backupStrategy(new NeverBackupStrategy())
                    .cleanStrategy(new NeverCleanStrategy())
                    .flattener(new PatternFlattener("{d HH:mm:ss.SSS} {t}: {m}"))
                    .build();
            logger = XLog.tag(tag).printers(printer).build();
            Logger previous = CATEGORY_LOGGERS.putIfAbsent(name, logger);
            if (previous != null) {
                logger = previous;
            }
        }
        return logger;
    }

    private static Logger debugLogger() {
        return categoryLogger("debug", "DEBUG");
    }

    private static Logger forestLogger() {
        return categoryLogger("forest", "FOREST");
    }

    private static Logger goldenBeansLogger() {
        return categoryLogger("goldenbeans", "GOLDENBEANS");
    }

    private static Logger farmLogger() {
        return categoryLogger("farm", "FARM");
    }

    private static Logger otherLogger() {
        return categoryLogger("other", "OTHER");
    }

    /** 信息记录：模块一轮结束时的摘要、统计概况等单独落到 info 文件。 */
    private static Logger infoLogger() {
        return categoryLogger("info", "INFO");
    }

    private static Logger errorLogger() {
        return categoryLogger("error", "ERROR");
    }

    /**
     * 当前账号简称（账号1、账号2…），由 {@code UserIdMap} 在 uid 变化时写入；未知时为 null。
     * <p>刻意缓存成普通字段，而不是每条日志回头去问 UserIdMap：本模块的 UI 进程里没有
     * libxposed API，而 UserIdMap 引用了 ApplicationHook（继承 XposedModule），在 UI 进程里
     * 触达它可能抛 NoClassDefFoundError 把界面搞崩。日志是全项目最高频的调用，
     * 不能背这个依赖。
     */
    private static volatile String accountLabel = null;

    /**
     * 当前线程绑定的账号简称。
     * <p>切号时全局 {@link #accountLabel} 会立刻变成新账号，而旧账号的线程要等到下一个检查点
     * 才真正退出，这期间它的日志会被打成新账号——看上去就是「两个账号在处理同一个任务」。
     * 任务线程起跑时把当时的账号简称快照进本字段，日志就始终归到它自己所属的账号。
     */
    private static final ThreadLocal<String> THREAD_ACCOUNT_LABEL = new ThreadLocal<>();

    public static void setAccountLabel(String label) {
        accountLabel = StringUtil.isEmpty(label) ? null : label;
    }

    /** 当前全局账号简称（切号后会立刻变成新账号） */
    public static String getAccountLabel() {
        return accountLabel;
    }

    /** 当前生效的账号简称：线程绑定优先（切号期间旧线程仍归旧账号），其次全局 */
    public static String currentAccountLabel() {
        String label = THREAD_ACCOUNT_LABEL.get();
        return label != null ? label : accountLabel;
    }

    /** 绑定当前线程的账号简称：任务线程起跑时调用，使本线程的日志不再受切号影响 */
    public static void bindThreadAccountLabel(String label) {
        if (StringUtil.isEmpty(label)) {
            THREAD_ACCOUNT_LABEL.remove();
        } else {
            THREAD_ACCOUNT_LABEL.set(label);
        }
    }

    /** 解绑当前线程的账号简称（任务线程收尾时调用） */
    public static void unbindThreadAccountLabel() {
        THREAD_ACCOUNT_LABEL.remove();
    }

    /**
     * 统一日志写入口：在消息前加上账号简称（账号1、账号2…），便于多账号下区分日志来源。
     * <p>序号由 {@code UserIdMap} 首次出现时分配并持久化，与配置页显示的账号序号一致；
     * 日志里**不写 uid、也不写昵称**，避免日志被分享/导出时把账号信息带出去。
     * <p>查看器按「时间 tag: 正文」解析，前缀会落在正文里，不影响解析。
     */
    /** 手机号脱敏：1[3-9] 开头、前后非数字的 11 位号码 → 138****1234（保留前3后4） */
    private static final Pattern PHONE_MASK_PATTERN = Pattern.compile("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)");

    /**
     * 邮箱脱敏：仅保留首字符与域名 → a***@example.com。
     * <p>仅对不超过 {@link #MAX_MASK_LENGTH} 的日志生效；超长日志（完整 RPC 响应）已提前跳过，
     * 此正则只在短串上运行，贪婪回溯开销被限制在毫秒级，不会卡死打日志线程。
     */
    private static final Pattern EMAIL_MASK_PATTERN = Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    /**
     * 凭据字段脱敏：token / openid / 授权码 / 会话等键值对，整值打码（保留键名便于定位）。
     * <p>只匹配 JSON 风格 {@code "key":"value"} 的字符串值，键名精确匹配、值需 ≥4 字符，
     * 避免误伤普通长数字；值用 {@code [^"]{4,}} 线性扫描，无回溯风险。
     */
    private static final Pattern CREDENTIAL_MASK_PATTERN = Pattern.compile(
            "(\"(?:token|accessToken|access_token|ssoToken|sessionId|session_id|authCode|auth_code|openid|openId|alispCode|alisp_code|refreshToken|refresh_token|idToken|id_token|jsCode|js_code|secret|password)\"\\s*:\\s*\")([^\"]{4,})(\")");

    /** 超过该长度的日志跳过正则脱敏：完整 RPC 响应等超长串本身不含可脱敏语义，只徒增开销与回溯风险。 */
    private static final int MAX_MASK_LENGTH = 2048;

    /**
     * 日志出口统一脱敏：手机号保留前3后4、邮箱仅保留首字符与域名。
     * <p>先邮箱后手机号：手机号邮箱（如 139****1234@163.com）的本地部分在邮箱阶段即被打码。
     * <p>前后边界 (?<!\\d) / (?!\\d) 限定 11 位整串，避免误伤订单号、时间戳、版本号与普通长数字。
     */
    private static String maskSensitive(String msg) {
        if (msg == null || msg.isEmpty() || msg.length() > MAX_MASK_LENGTH) {
            return msg;
        }
        if (msg.indexOf('@') >= 0) {
            msg = EMAIL_MASK_PATTERN.matcher(msg).replaceAll("$1***@$2");
        }
        if (msg.indexOf('1') >= 0) {
            msg = PHONE_MASK_PATTERN.matcher(msg).replaceAll("$1****$3");
        }
        if (msg.indexOf('"') >= 0) {
            msg = CREDENTIAL_MASK_PATTERN.matcher(msg).replaceAll("$1***$3");
        }
        return msg;
    }

    private static String withUser(String msg) {
        // 线程绑定优先：切号期间旧账号线程的日志仍归旧账号，不会被新账号"抢走"
        String label = THREAD_ACCOUNT_LABEL.get();
        if (label == null) {
            label = accountLabel;
        }
        String masked = maskSensitive(msg);
        return label == null ? masked : "[" + label + "]" + masked;
    }

    /**
     * 模块结果日志：只写各自的分类文件。
     * <p>运行日志不再双写一份——它只承载流程（模块线程的流程日志由 {@link #beginModule} 决定 tag），
     * 模块结果统一到分类页查看。
     */
    private static void writeModuleLog(String s, Boolean toFile, Logger fileTarget) {
        if (isRecordNoise(s)) {
            runtimeOnly(s);
            return;
        }
        String msg = withUser(s);
        if (Boolean.TRUE.equals(toFile)) {
            fileTarget.i(msg);
        }
        writeTotalLog(msg);
    }

    /** 森林/庄园/其他按调用的分类方法落各自主分类文件；仅好友仍写入独立分类。 */
    private static void writeTaggedLog(String s, String categoryTag, Boolean categoryEnabled, Logger categoryLogger) {
        if (isRecordNoise(s)) {
            runtimeOnly(s);
            return;
        }
        try {
            String msg = withUser(s);
            String tag = MODULE_TAG.get();
            boolean routed = SEPARATE_MODULE_TAGS.contains(tag) && !tag.equals(categoryTag);
            if (routed) {
                if (io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.isModuleLogEnabled(tag)) {
                    Logger moduleLogger = moduleLoggerOf(tag);
                    if (moduleLogger != null) {
                        moduleLogger.i(msg);
                    }
                }
            } else if (Boolean.TRUE.equals(categoryEnabled)) {
                categoryLogger.i(msg);
            }
            writeTotalLog(msg);
        } catch (Throwable ignored) {
        }
    }

    private static void writeInfo(String s) {
        if (!io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableInfoLog()) {
            return;
        }
        infoLogger().i(withUser(s));
    }

    /** 本线程在「代际作废」期间被静音的错误日志条数 */
    private static final ThreadLocal<Integer> staleLogDropped = ThreadLocal.withInitial(() -> 0);

    /** 取出并清零本线程被静音的错误日志条数 */
    public static int takeDroppedStaleLogCount() {
        int dropped = staleLogDropped.get();
        staleLogDropped.set(0);
        return dropped;
    }

    /** 还原上层残留计数：嵌套执行时与 {@link RunGeneration#restore} 一样分层，数字不串 */
    public static void restoreDroppedStaleLogCount(int prev) {
        if (prev == 0) {
            staleLogDropped.remove();
        } else {
            staleLogDropped.set(prev);
        }
    }

    /**
     * 错误日志双写（异常日志 + 运行日志）：消息统一带 uid 前缀。
     */
    private static void writeError(String s) {
        // 本代已作废：此后本线程的错误日志都是收尾噪音（成片 catch(Throwable) 各打一行），整段静音；
        // 丢弃条数累计，任务收尾时报告，避免把这段时间的真故障无声吞掉
        if (RunGeneration.isStale()) {
            staleLogDropped.set(staleLogDropped.get() + 1);
            return;
        }
        boolean toError = io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableViewErrorLog();
        boolean toRuntime = runtimeFileLoggingEnabled
                && io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableViewRuntimeLog();
        if (!toError && !toRuntime) {
            return;
        }
        String msg = withUser(s);
        if (toError) {
            errorLogger().i(msg);
        }
        if (toRuntime) {
            runtimeLoggerOf(MODULE_TAG.get()).i(msg);
        }
    }

    public static void i(String s) {
        runtimeWrite(s);
    }

    /**
     * 信息记录：模块一轮结束时输出的一行概况（如「游戏中心🎮[账号1]金币:120;今日签到:已签」）。
     * <p>运行日志保留过程副本，同时单独写到「信息记录」文件，便于在日志页其他记录后集中查看。
     */
    public static void info(String s) {
        runtimeWrite(s);
        writeInfo(s);
    }

    /**
     * 信息记录里的数值展示：null（接口失败/字段缺失）显示空格，读到真实值（含 0）正常显示。
     */
    public static String n(Integer value) {
        return value == null ? " " : Integer.toString(value);
    }

    public static void i(String tag, String s) {
        runtimeOnly(tag + ", " + s);
    }

    /**
     * 当前任务线程的模块日志计数：用于判断某模块本轮是否产生了实际动作。
     * 计数与各日志开关无关，开关关闭时同样计数。
     */
    private static final ThreadLocal<int[]> MODULE_LOG_COUNTER = new ThreadLocal<>();

    /**
     * 开始统计当前线程的模块日志条数（由 ModelTask 在模块 run() 前调用）
     */
    public static void startModuleLogCount() {
        MODULE_LOG_COUNTER.set(new int[]{0});
    }

    /**
     * 结束统计并返回当前线程的模块日志条数
     */
    public static int stopModuleLogCount() {
        int[] counter = MODULE_LOG_COUNTER.get();
        MODULE_LOG_COUNTER.remove();
        return counter == null ? 0 : counter[0];
    }

    private static void countModuleLog() {
        int[] counter = MODULE_LOG_COUNTER.get();
        if (counter != null) {
            counter[0]++;
        }
    }

    public static void record(String str) {
        countModuleLog();
        // 记录日志(record)已停用,只按「查看运行日志」开关写入运行日志
        runtimeWrite(str);
    }

    /**
     * system 记录(配置加载/保存/重置等)：统一并入运行日志，不再单独写 system.&lt;date&gt;.log。
     * <p>这些调用点旁边本就有一条内容相同的 Log.i，单独建文件只是重复副本，
     * 而且查看器里也没有对应的日志类目。仍受「查看运行日志」开关控制。
     */
    public static void system(String tag, String s) {
        runtimeOnly(tag + ", " + s);
    }

    public static void forest(String s) {
        countModuleLog();
        // 森林日志里出现封禁提示时，立即触发本轮封禁跳过策略；无论森林记录开关是否开启都要检测。
        io.github.daqinshihuang.sesame.model.base.TaskCommon.checkForestRestrict(s);
        writeTaggedLog(s, "FOREST", io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableForestLog(), forestLogger());
    }

    public static void goldenBeans(String s) {
        countModuleLog();
        writeModuleLog(s, io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableGoldenBeansLog(), goldenBeansLogger());
    }

    public static void farm(String s) {
        countModuleLog();
        writeTaggedLog(s, "FARM", io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableFarmLog(), farmLogger());
    }

    public static void other(String s) {
        countModuleLog();
        writeTaggedLog(s, "OTHER", io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableOtherLog(), otherLogger());
    }

    /**
     * 模块收尾汇总：按当前线程所属模块（{@link #MODULE_TAG}）路由到对应的分类文件。
     * <p>用于 {@code ModelTask} 在模块 run() 结束后打「本轮完成 / 本轮无操作」，是各模块结果汇总的
     * 唯一入口——新增模块只要在 {@code ModelGroup} 里给了 code，这里自动选对分类文件。
     * <p>路由：森林/物种/保护/海洋（FOREST/SPECIES/PROTECT/OCEAN）→ forest；庄园/新村/农场（FARM/STALL/ORCHARD）→ farm；
     * 金豆（GOLDENBEANS）→ goldenBeans；其余（运动/会员/经营/AI/其他）→ other。
     */
    /** 本线程本轮是否还有未处理完的任务（模块可显式声明，见 {@link #markUnresolved}） */
    private static final ThreadLocal<Boolean> MODULE_UNRESOLVED = ThreadLocal.withInitial(() -> false);

    /** 重置本轮未完成标记（由 {@code ModelTask} 在模块 run() 前调用） */
    public static void resetUnresolved() {
        MODULE_UNRESOLVED.set(false);
    }

    /** 模块声明本轮仍有待完成/待领取的任务，收尾汇总会据此打「⏳仍有待处理」 */
    public static void markUnresolved() {
        MODULE_UNRESOLVED.set(true);
    }

    /** 本线程本轮是否有未完成的任务 */
    public static boolean isUnresolved() {
        Boolean v = MODULE_UNRESOLVED.get();
        return v != null && v;
    }

    public static void moduleSummary(String s) {
        String tag = MODULE_TAG.get();
        if ("FOREST".equals(tag) || "SPECIES".equals(tag) || "PROTECT".equals(tag) || "OCEAN".equals(tag)) {
            forest(s);
        } else if ("FARM".equals(tag) || "STALL".equals(tag) || "ORCHARD".equals(tag)) {
            farm(s);
        } else if ("GOLDENBEANS".equals(tag)) {
            goldenBeans(s);
        } else {
            other(s);
        }
    }

    public static void debug(String s) {
        if (!io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableDebugLog()) {
            return;
        }
        debugLogger().d(withUser(s));
    }

    /** 详细过程日志：仅在开启「运行日志」时落盘，避免把分类页刷成长文本。 */
    public static void detail(String s) {
        try {
            if (!io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableViewRuntimeLog()) {
                return;
            }
            runtimeLogger.i(withUser(s));
        } catch (Throwable ignored) {
        }
    }

    /** 手动监控不依赖 PC 调试；写入前再次读开关，停止后连在途回调也不会落盘。 */
    public static void capture(String s) {
        try {
            boolean enabled = Boolean.TRUE.equals(io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getEnableDebugLog())
                    || (Boolean.TRUE.equals(io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getGameAutoCapture())
                    && Boolean.TRUE.equals(io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getGameCaptureActive()));
            if (enabled) {
                debugLogger().d(withUser(s));
            }
        } catch (Throwable ignored) {
        }
    }

    public static void error(String s) {
        writeError(s);
    }

    public static void error(String tag, String s) {
        error(tag + ", " + s);
    }

    public static void printStackTrace(Throwable t) {
        // 代际作废不是故障：不写堆栈，避免切号/重载时在每个剩余动作上刷屏
        if (t instanceof TaskCancelledException) {
            return;
        }
        if (logBlankResponseParse(t)) {
            return;
        }
        writeError(android.util.Log.getStackTraceString(t));
    }

    public static void printStackTrace(String tag, Throwable t) {
        if (t instanceof TaskCancelledException) {
            return;
        }
        if (logBlankResponseParse(t)) {
            return;
        }
        writeError(tag + ", " + android.util.Log.getStackTraceString(t));
    }

    /**
     * RPC 超时/离线/代际作废时回包为 null，调用方直接 {@code new JSONObject(回包)} 会抛空指针。
     * <p>这是「无响应」的数据问题而不是代码缺陷：只在运行日志留一行（带首个业务栈帧），
     * 不写异常日志的整段堆栈，避免一次断网就把异常页刷满同一类堆栈。
     *
     * @return true 表示已按「回包为空」记录，调用方不再打印堆栈
     */
    private static boolean logBlankResponseParse(Throwable t) {
        if (!(t instanceof NullPointerException)) {
            return false;
        }
        StackTraceElement[] frames = t.getStackTrace();
        if (frames.length == 0) {
            return false;
        }
        String top = frames[0].getClassName();
        if (top == null || !(top.startsWith("org.json.JSONObject") || top.startsWith("org.json.JSONTokener"))) {
            return false;
        }
        String where = "";
        for (StackTraceElement frame : frames) {
            String name = frame.getClassName();
            if (name != null && name.startsWith("io.github.daqinshihuang.sesame")) {
                where = "（" + name.substring(name.lastIndexOf('.') + 1) + ":" + frame.getLineNumber() + "）";
                break;
            }
        }
        record("RPC 无响应（超时或网络不可用），跳过本次回包解析" + where);
        return true;
    }

    /**
     * 记录异常：一次调用同时写异常日志与运行日志，替代成对出现的
     * {@code Log.i(TAG, "xxx err:"); Log.printStackTrace(TAG, t);}。
     * <p>原先那种写法会占两行、只写其中一行时不易察觉，且运行日志里同一个异常会出现两行。
     *
     * @param tag 标签（通常传 TAG）
     * @param msg 说明，如 "answerQuestion err:"
     * @param t   异常
     */
    public static void err(String tag, String msg, Throwable t) {
        if (t instanceof TaskCancelledException) {
            return;
        }
        if (logBlankResponseParse(t)) {
            return;
        }
        writeError(tag + ", " + msg + "\n" + android.util.Log.getStackTraceString(t));
    }

    public static String getFormatDateTime() {
        SimpleDateFormat simpleDateFormat = DATE_TIME_FORMAT_THREAD_LOCAL.get();
        if (simpleDateFormat == null) {
            simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        }
        return simpleDateFormat.format(new Date());
    }

    public static String getFormatDate() {
        return getFormatDateTime().split(" ")[0];
    }

    public static String getFormatTime() {
        return getFormatDateTime().split(" ")[1];
    }

    /* //日期转换为时间戳 */
    public static long timeToStamp(String timers) {
        Date d = new Date();
        long timeStamp;
        try {
            SimpleDateFormat simpleDateFormat = OTHER_DATE_TIME_FORMAT_THREAD_LOCAL.get();
            if (simpleDateFormat == null) {
                simpleDateFormat = new SimpleDateFormat("yyyy.MM.dd HH:mm:ss", Locale.getDefault());
            }
            Date newD = simpleDateFormat.parse(timers);
            if (newD != null) {
                d = newD;
            }
        } catch (ParseException e) {
            // 解析不了就退回「当前时间」：调用方仍拿到可用值，但要留痕
            debug("时间解析失败，退回当前时间: " + timers);
        }
        timeStamp = d.getTime();
        return timeStamp;
    }

    /**
     * 当天日志文件名（按天，不带分段），用于钉钉侧自管日志定位：
     * {@code <name>.yyyy-MM-dd.log}。
     */
    public static String getLogFileName(String logName) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        return logName + "." + sdf.format(new Date()) + ".log";
    }

    /**
     * 分类日志的分段文件名生成器。
     * <p>按「大小 + 跨天」切段：单段写满 {@link #SEGMENT_MAX_BYTES} 才切到下一段，
     * 或跨过 24 小时顺带换新文件。进程重启、多进程注入时会沿用目录里最新的同前缀
     * 文件继续追加，避免每次启动都产生一个几十 KB 的碎片文件。文件名带毫秒级起点：
     * {@code debug.20261208-201012.345.log}，字典序即时间序。
     */
    public static class CustomDateFileNameGenerator implements FileNameGenerator {

        /** 单段最长保留时长：24 小时，正常情况下一天最多一个文件 */
        private static final long SEGMENT_ROLL_MS = 24 * 60 * 60 * 1000L;

        /** 单段大小上限：4 MB，写满后才切段 */
        private static final long SEGMENT_MAX_BYTES = 4L * 1024 * 1024;

        /** 只在最近一天内的文件上续写，避免把很久以前的名字重新唤醒 */
        private static final long ADOPT_MAX_AGE_MS = 24 * 60 * 60 * 1000L;

        /** 大小检查间隔：每条日志都 stat 一次太浪费，2 秒检查一次足够 */
        private static final long SIZE_CHECK_INTERVAL_MS = 2_000L;

        private final String name;
        private final SimpleDateFormat fileNameFormat =
                new SimpleDateFormat("yyyyMMdd-HHmmss.SSS", Locale.US);

        private long segmentStart = 0L;
        private String currentName;
        private long lastSizeCheck;

        public CustomDateFileNameGenerator(String name) {
            this.name = name;
            adoptLatestSegment();
        }

        /**
         * 进程重启或多进程注入时，沿用目录里最新的同名前缀文件继续写。
         * 这样运行日志不会因为每次启动都被拆成几十个几十 KB 的小文件。
         */
        private void adoptLatestSegment() {
            try {
                File[] files = FileUtil.LOG_DIRECTORY_FILE.listFiles();
                if (files == null) {
                    return;
                }
                File newest = null;
                for (File file : files) {
                    if (!file.isFile()) {
                        continue;
                    }
                    String fileName = file.getName();
                    if (!fileName.startsWith(name + ".") || !fileName.endsWith(".log")) {
                        continue;
                    }
                    if (newest == null || fileName.compareTo(newest.getName()) > 0) {
                        newest = file;
                    }
                }
                if (newest == null || newest.length() >= SEGMENT_MAX_BYTES) {
                    return;
                }
                String stamp = newest.getName()
                        .substring(name.length() + 1, newest.getName().length() - 4);
                long start = fileNameFormat.parse(stamp).getTime();
                if (System.currentTimeMillis() - start >= ADOPT_MAX_AGE_MS) {
                    return;
                }
                segmentStart = start;
                currentName = newest.getName();
                lastSizeCheck = System.currentTimeMillis();
            } catch (Throwable ignored) {
                // 文件名解析失败就按新文件开始，不影响日志写入
            }
        }

        @Override
        public boolean isFileNameChangeable() {
            return true;
        }

        @Override
        public synchronized String generateFileName(int logLevel, long timestamp) {
            // 当前指向的分段若已被清理（clearLog 删除），先作废再重新沿用
            if (currentName != null
                    && !new File(FileUtil.LOG_DIRECTORY_FILE, currentName).exists()) {
                currentName = null;
                segmentStart = 0L;
            }
            // 构造时（类加载阶段）外部存储可能尚未就绪，adoptLatestSegment 会扑空；
            // 到真正第一次写日志时再补扫一次，尽量沿用最新同前缀文件，避免冷启动每轮都新建一个空文件。
            if (currentName == null) {
                adoptLatestSegment();
            }
            boolean roll = currentName == null
                    || timestamp - segmentStart >= SEGMENT_ROLL_MS
                    || sizeLimitReached(timestamp);
            if (roll) {
                // 同一毫秒内连续切段时 +1ms，保证文件名不重复且仍按时间递增
                segmentStart = currentName == null ? timestamp : Math.max(timestamp, segmentStart + 1);
                currentName = name + "." + fileNameFormat.format(new Date(segmentStart)) + ".log";
                lastSizeCheck = timestamp;
            }
            return currentName;
        }

        private boolean sizeLimitReached(long now) {
            if (currentName == null || now - lastSizeCheck < SIZE_CHECK_INTERVAL_MS) {
                return false;
            }
            lastSizeCheck = now;
            return new File(FileUtil.LOG_DIRECTORY_FILE, currentName).length() >= SEGMENT_MAX_BYTES;
        }
    }


    // ===== Sesame-F 融合补回（GR 能力，byff 未包含） =====
    public static void switchLog(String s) {
        if (runtimeFileLoggingEnabled) {
            switchLogger.i(withUser(s));
        }
    }
}
