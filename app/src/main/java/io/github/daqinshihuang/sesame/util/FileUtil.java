package io.github.daqinshihuang.sesame.util;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import io.github.daqinshihuang.sesame.hook.Toast;
import io.github.daqinshihuang.sesame.model.normal.base.BaseModel;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class FileUtil {
    private static final String TAG = FileUtil.class.getSimpleName();
    /** 账号目录名白名单：uid 由宿主给出，拼进路径前必须挡住「..」与路径分隔符 */
    private static final Pattern USER_ID_PATTERN = Pattern.compile("[0-9A-Za-z_-]+");
    //路径
    public static final String CONFIG_DIRECTORY_NAME = "sesame-F";
    // 共享目录（Android/media/<宿主>/sesame-F）在 Android 17 上可能整体不可读写。
    // 降级时会把私有目录路径写进标记文件，下次进程启动在这里直接读出来，
    // 保证 Log 的静态打印机构造时就已经指向可用目录（否则日志仍会写失败）。
    public static volatile File MAIN_DIRECTORY_FILE = resolveMainDirectory();
    public static volatile File CONFIG_DIRECTORY_FILE = getConfigDirectoryFile();
    public static volatile File LOG_DIRECTORY_FILE = getLogDirectoryFile();
    /** 共享目录是否可正常读写；false 表示已降级到宿主私有目录 */
    private static volatile boolean sharedStorageUsable = true;
    private static volatile boolean sharedStorageChecked = false;
    /** 宿主私有目录下的同名子目录，只放凭据类文件（令牌等），共享目录的替代 */
    private static volatile File privateDirectoryFile;
    /** 当前进程是否为注入在宿主（支付宝）里的进程：日志写入端据此分流 */
    private static volatile Boolean hostProcess;
    /** 宿主进程里共享目录是否可写（懒探测一次）；不可写时日志改写宿主内部私有目录 */
    private static volatile Boolean hostSharedLogWritable;
    /** 本进程日志目录：首次算出后固定，不再随配置目录降级/恢复而变 */
    private static volatile File logDirectoryFixed;
    /** 日志目录是否在宿主私有目录（按当初的选择记录，供 /logs/list 告知模块 App） */
    private static volatile boolean logDirectoryPrivate;
    /** UI 进程没有 UserIdMap.currentUid，用最近一次 ConfigV2.load 的账号定位其数据目录。 */
    private static volatile String lastConfigUserId;
    private static File cityCodeFile;
    private static File wuaFile;
    
    // 备份相关配置（可根据需求调整n值，比如n=3则A/B/C循环）
    private static int BACKUP_MAX_COUNT = 5; // 配置读取失败时的默认值
    private static final String BACKUP_DIR_NAME = "bak"; // 备份子目录名
    public static final String BACKUP_FILE_PREFIX = "config_v2_";
    public static final String BACKUP_FILE_EXT = ".json";
    
    /** 备份保留份数：读 BaseModel 配置，失败回退 5 */
    public static int getBackupMaxCountFromConfig() {
        try {
            // 库里的字段名就拼作 bakupConfigDays，别"修正"成 backupConfigDays
            Integer configCount = BaseModel.backupConfigDays.getValue();
            
            //校验配置值有效性（非正数则用默认值）
            if (configCount != null && configCount > 0) {
                // 限制最大备份数量，防止配置错误导致问题
                int maxLimit = 26; // A-Z最多26个
                return Math.min(configCount, maxLimit);
            } else {
                Log.error("BaseModel中备份份数配置无效（值：" + configCount + "），使用默认值" + 5);
                return 5;
            }
        } catch (Exception e) {
            // 捕获所有异常（BaseModel实例获取失败/方法调用失败等）
            Log.error("读取BaseModel备份配置失败，使用默认值" + 5);
            Log.printStackTrace("FileUtil.getBackupMaxCountFromConfig", e);
            return 5;
        }
    }
    
    /** 备份根目录 sesame/bak */
    public static File getBackupDirectoryFile() {
        File mainDir = getMainDirectoryFile();
        File backupDir = new File(mainDir, BACKUP_DIR_NAME);
        if (!backupDir.exists()) {
            backupDir.mkdirs(); // 不存在则创建
        }
        return backupDir;
    }
    
    /** 备份后缀 A/B/C…（index 0=A） */
    public static String getBackupSuffix(int index) {
        return String.valueOf((char) ('A' + index));
    }
    
    /** 指定用户当天是否已备份过 config_v2 */
    public static boolean isConfigV2BackedUpTodayForUser(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig(); // 动态获取份数
        
        // 遍历所有可能的备份后缀（A/B/C...）
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File backupFile = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (backupFile.exists() && isFileModifiedToday(backupFile)) {
                return true; // 当天已有备份
            }
        }
        return false;
    }
    
    /** 文件是否为当天修改 */
    private static boolean isFileModifiedToday(File file) {
        long fileLastModified = file.lastModified();
        // 防护：文件不存在/无修改时间
        if (fileLastModified == 0L) {
            return false;
        }
        // 复用 Log 类的线程安全日期格式化器
        SimpleDateFormat dateFormat = Log.DATE_FORMAT_THREAD_LOCAL.get();
        if (dateFormat == null) {
            dateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        }
        // 格式化文件修改日期和当前日期
        String fileDate = dateFormat.format(new Date(fileLastModified));
        String todayDate = dateFormat.format(new Date());
        // 对比日期字符串
        return fileDate.equals(todayDate);
    }
    
    /**
     * 彻底删除一个账号：数据目录、滚动备份、旧版单文件配置。
     * <p>不保留任何「已删除」记录：该账号再次登录时目录会被正常重建，重新出现在列表里。
     * <p>序号（accountIndex.json）故意不回收——历史日志里的「账号N」必须仍指向该账号。
     */
    public static boolean deleteAccount(String userId) {
        if (!isSafeUserId(userId)) {
            return false;
        }
        boolean ok = deleteRecursively(new File(CONFIG_DIRECTORY_FILE, userId));
        File[] backups = getBackupDirectoryFile().listFiles();
        if (backups != null) {
            String prefix = BACKUP_FILE_PREFIX + userId + "_";
            for (File backup : backups) {
                if (backup.isFile() && backup.getName().startsWith(prefix) && !backup.delete()) {
                    ok = false;
                }
            }
        }
        // 旧版未分目录的配置：留着的话下次加载会把它迁移回来
        File legacyFile = new File(CONFIG_DIRECTORY_FILE, "config_v2-" + userId + ".json");
        if (legacyFile.exists() && !legacyFile.delete()) {
            ok = false;
        }
        return ok;
    }
    
    /** 递归删除目录/文件；不存在视为成功 */
    private static boolean deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return true;
        }
        boolean ok = true;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    ok = deleteRecursively(child) && ok;
                }
            }
        }
        return file.delete() && ok;
    }
    
    // ===== 宿主进程存活探测（文件锁）=====
    /** 注入进程启动时对 main 目录下这个文件加独占锁并一直持有，进程退出后由内核自动释放 */
    private static final String HOST_LOCK_FILE_NAME = "host.lock";
    private static RandomAccessFile hostLockRaf;
    private static FileLock hostLock;
    
    public static File getHostLockFile() {
        return new File(MAIN_DIRECTORY_FILE, HOST_LOCK_FILE_NAME);
    }
    
    /**
     * 宿主（支付宝）主进程是否仍在运行。
     * <p>注入进程在 {@code ApplicationHook} 里对 host.lock 加独占锁，进程被杀后内核自动释放，
     * 所以「锁能被拿到」等价于「宿主没在跑」。宿主运行期间它的注入进程会不断重写账号目录，
     * 此时删账号一定会被写回来，删除操作必须先挡掉。
     */
    public static boolean isHostRunning() {
        File lockFile = getHostLockFile();
        RandomAccessFile raf = null;
        FileChannel channel = null;
        FileLock lock = null;
        try {
            File dir = lockFile.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            raf = new RandomAccessFile(lockFile, "rw");
            channel = raf.getChannel();
            lock = channel.tryLock();
            return lock == null;
        } catch (OverlappingFileLockException e) {
            // 本进程已持有（正常不会发生），按「在运行」处理更安全
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            // 探测不了就当作在运行：宁可拒绝删除，也不要删了又被写回来
            return true;
        } finally {
            if (lock != null) {
                try {
                    lock.release();
                } catch (Throwable ignored) {
                }
            }
            if (channel != null) {
                try {
                    channel.close();
                } catch (Throwable ignored) {
                }
            }
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
    
    /**
     * 注入进程侧调用：抢占 host.lock 并持有到进程结束，供模块 App 判断宿主是否在运行。
     * <p>只在宿主主进程调用（写账号数据的也只有主进程）。
     */
    public static synchronized void acquireHostLock() {
        if (hostLock != null) {
            return;
        }
        // 模块 App 恰好在这一瞬间做探测时会短暂占锁，重试几次即可
        for (int i = 0; i < 3 && hostLock == null; i++) {
            RandomAccessFile raf = null;
            try {
                File lockFile = getHostLockFile();
                File dir = lockFile.getParentFile();
                if (dir != null && !dir.exists()) {
                    dir.mkdirs();
                }
                raf = new RandomAccessFile(lockFile, "rw");
                FileLock lock = raf.getChannel().tryLock();
                if (lock != null) {
                    hostLockRaf = raf;
                    hostLock = lock;
                    return;
                }
            } catch (Throwable t) {
                Log.printStackTrace(TAG, t);
            }
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
            try {
                Thread.sleep(30);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
    
    /**
     * 该用户下一个要用的备份文件：按 A→B→C 顺序循环覆盖，不按修改时间挑最旧。
     */
    private static File findNextBackupFileForUser(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig(); // 动态获取份数
        
        // 步骤1：遍历所有后缀（A→B→C），找到第一个「不存在」的文件
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (!file.exists()) {
                return file; // 找到未使用的后缀，返回该文件
            }
        }
        
        // 步骤2：所有后缀都已使用，找到「修改时间最早」的后缀文件（循环覆盖）
        // （注：这里保留时间排序是为了循环时覆盖最早的，保证A→B→C→A的逻辑）
        File oldestFile = null;
        long oldestTime = Long.MAX_VALUE;
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            long fileTime = file.lastModified();
            if (fileTime < oldestTime) {
                oldestTime = fileTime;
                oldestFile = file;
            }
        }
        
        // 兜底：理论上不会为空，因为步骤1已确认所有文件都存在
        return oldestFile != null ? oldestFile : new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_A" + BACKUP_FILE_EXT);
    }
    
    /**
     * 写盘前快照（覆盖式，不受「每日一次」限制）：保证每次覆盖前都留一份上一版，
     * 与 backupConfigV2WithRolling 的每日滚动解耦。
     */
    public static void backupConfigV2BeforeWrite(String userId) {
        try {
            File originalFile = StringUtil.isEmpty(userId) ? getDefaultConfigV2File() : getConfigV2File(userId);
            if (!originalFile.exists()) {
                return;
            }
            File prevFile = new File(originalFile.getParentFile(), "config_v2.prev.json");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Files.copy(originalFile.toPath(), prevFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            Log.printStackTrace(FileUtil.class.getSimpleName(), e);
        }
    }

    /** config_v2 的 n 天滚动备份：每日一次，按 A→B→C 循环 */
    public static void backupConfigV2WithRolling(String userId) {
        BACKUP_MAX_COUNT = getBackupMaxCountFromConfig();
        // 1. 校验：当天已备份则跳过
        if (isConfigV2BackedUpTodayForUser(userId)) {
            Log.record(FileUtil.class.getSimpleName()+"#用户[" + (StringUtil.isEmpty(userId) ? "default" : userId) + "]当天已备份，跳过");
            return;
        }
        
        // 2. 获取原配置文件
        File originalFile = StringUtil.isEmpty(userId) ? getDefaultConfigV2File() : getConfigV2File(userId);
        if (!originalFile.exists()) {
            Log.error("原配置文件不存在，跳过备份: " + originalFile.getPath());
            return;
        }
        
        // 3. 找到该用户下一个要使用的备份文件（按A→B→C顺序）
        File targetFile = findNextBackupFileForUser(userId); // 替换为新的方法
        
        // 5. 执行备份（覆盖目标文件）
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Files.copy(originalFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Log.record("备份成功🔄配置覆盖滚动" + BACKUP_MAX_COUNT + "次循环#用户:" + (StringUtil.isEmpty(userId) ? "default" : io.github.daqinshihuang.sesame.util.idMap.UserIdMap.getAccountLabel(userId)) + "#备份文件:" + getBackupDirectoryFile().getPath() + "/" + targetFile.getName());
        } catch (IOException e) {
            Log.printStackTrace(FileUtil.class.getSimpleName(), e);
            Log.error("备份失败|用户: " + (StringUtil.isEmpty(userId) ? "default" : userId) + "|原因: " + e.getMessage());
        }
    }
    
    /** @return 该用户最新的备份文件 */
    public static File findLatestBackupFile(String userId) {
        String safeUserId = StringUtil.isEmpty(userId) ? "default" : userId;
        File backupDir = getBackupDirectoryFile();
        int maxCount = getBackupMaxCountFromConfig();
        
        File latestFile = null;
        long latestTime = 0;
        
        for (int i = 0; i < maxCount; i++) {
            String suffix = getBackupSuffix(i);
            File file = new File(backupDir, BACKUP_FILE_PREFIX + safeUserId + "_" + suffix + BACKUP_FILE_EXT);
            if (file.exists()) {
                long fileTime = file.lastModified();
                if (fileTime > latestTime) {
                    latestTime = fileTime;
                    latestFile = file;
                }
            }
        }
        
        return latestFile;
    }
    
    @SuppressWarnings("deprecation")
    private static File getMainDirectoryFile() {
        String storageDirStr = Environment.getExternalStorageDirectory() + File.separator + "Android" + File.separator + "media" + File.separator + ClassUtil.PACKAGE_NAME;
        File storageDir = new File(storageDirStr);
        File mainDir = new File(storageDir, CONFIG_DIRECTORY_NAME);
        if (mainDir.exists()) {
            if (mainDir.isFile()) {
                mainDir.delete();
                mainDir.mkdirs();
            }
        }
        else {
            mainDir.mkdirs();
            /*File oldDirectory = new File(Environment.getExternalStorageDirectory(), CONFIG_DIRECTORY_NAME);
            if (oldDirectory.exists()) {
                File deprecatedFile = new File(oldDirectory, "deprecated");
                if (!deprecatedFile.exists()) {
                    copyFile(oldDirectory, mainDirectory, "config.json");
                    copyFile(oldDirectory, mainDirectory, "friendId.list");
                    copyFile(oldDirectory, mainDirectory, "cooperationId.list");
                    copyFile(oldDirectory, mainDirectory, "reserveId.list");
                    copyFile(oldDirectory, mainDirectory, "statistics.json");
                    copyFile(oldDirectory, mainDirectory, "cityCode.json");
                    try {
                        deprecatedFile.createNewFile();
                    } catch (Throwable ignored) {
                    }
                }
            }*/
        }
        return mainDir;
    }
    
    private static File getLogDirectoryFile() {
        // 本进程的日志目录一旦定下就不再改：Log 的 FilePrinter 是静态构造的，改字段只会让
        // 「服务器读的目录」和「写入端实际写的目录」分叉，反而更难排查
        File fixed = logDirectoryFixed;
        if (fixed != null) {
            return fixed;
        }
        File logDir = null;
        boolean privateDir = false;
        // 宿主进程 + 共享目录不可写：日志改到宿主内部私有目录（files/sesame-F/log）。
        // 模块 App 读不到那里，日志页经 ModuleHttpServer 的 /logs/* 增量拉取后合并展示。
        if (isHostProcess() && !isHostSharedLogWritable()) {
            File privateLog = getHostPrivateLogDirectoryFile();
            // 私有目录都建不出来就退回共享目录：宁可维持原来的坏状态，也不要凭空丢日志
            if (privateLog != null && (privateLog.isDirectory() || privateLog.mkdirs() || privateLog.isDirectory())) {
                logDir = privateLog;
                privateDir = true;
            }
        }
        if (logDir == null) {
            logDir = new File(MAIN_DIRECTORY_FILE, "log");
        }
        if (logDir.exists()) {
            if (logDir.isFile()) {
                logDir.delete();
                logDir.mkdirs();
            }
        }
        else {
            logDir.mkdirs();
        }
        logDirectoryPrivate = privateDir;
        logDirectoryFixed = logDir;
        return logDir;
    }

    /** 当前进程是否注入在宿主里：模块 App 进程创建的是自己的 Application，不是宿主进程 */
    public static boolean isHostProcess() {
        Boolean cached = hostProcess;
        if (cached == null) {
            cached = currentProcessName().startsWith(ClassUtil.PACKAGE_NAME);
            hostProcess = cached;
        }
        return cached;
    }

    /** 当前进程名；读不到时返回空串（按「模块 App 进程」处理，日志仍写共享目录） */
    private static String currentProcessName() {
        try {
            byte[] raw = Files.readAllBytes(java.nio.file.Paths.get("/proc/self/cmdline"));
            int end = 0;
            while (end < raw.length && raw[end] != 0) {
                end++;
            }
            return new String(raw, 0, end, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 宿主进程里共享目录是否可写，只探测一次。
     * <p>在 Log 的静态打印机构造之前就要有结果，否则降级发生在日志打印器建好之后，
     * 本次进程的日志仍会写进不可用目录（表现为一堆 0 字节文件）。initSharedStorage
     * 探测后会把结果写回这里，避免恢复可用后仍沿用旧结论。
     */
    private static boolean isHostSharedLogWritable() {
        Boolean cached = hostSharedLogWritable;
        if (cached == null) {
            cached = canWriteQuietly(getMainDirectoryFile());
            hostSharedLogWritable = cached;
        }
        return cached;
    }

    /**
     * 不写日志的可写性探测。
     * <p>{@link #probeWritable} 失败时会调 Log，而本方法在 FileUtil 类初始化阶段被调用，
     * 此时 LOG_DIRECTORY_FILE 还没赋值：一旦触发 Log 的静态初始化就会拿到 null 而整类报废。
     * 这里只做「建 → 写 → 删」，任何异常都只返回 false。
     */
    private static boolean canWriteQuietly(File dir) {
        File probe = null;
        try {
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return false;
            }
            probe = new File(dir, ".write_probe");
            probe.delete();
            if (!probe.createNewFile()) {
                return false;
            }
            try (FileOutputStream out = new FileOutputStream(probe)) {
                out.write(new byte[]{'o', 'k'});
                out.flush();
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (probe != null && probe.exists()) {
                probe.delete();
            }
        }
    }

    /** 宿主内部私有目录下的日志目录；路径推不出来时返回 null（退回共享目录） */
    private static File getHostPrivateLogDirectoryFile() {
        try {
            int userId = android.os.Process.myUid() / 100000;
            File files = new File("/data/user/" + userId + File.separator + ClassUtil.PACKAGE_NAME + File.separator + "files");
            return new File(new File(files, CONFIG_DIRECTORY_NAME), "log");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 宿主日志是否已改写到私有目录（模块 App 需要经本地 HTTP 拉取才能看到） */
    public static boolean isLogDirectoryPrivate() {
        // 记录的是「当初为什么选这个目录」，而不是再拿路径去比：降级时主目录也可能落在
        // 宿主自己的 files/sesame-F，路径比较会把「私有」误判成「共享」
        return logDirectoryPrivate;
    }
    
    /** 模块（支付宝侧）日志目录：供钉钉侧读取 energy.log 做能量对账 */
    public static File getAlipayLogDirectory() {
        return LOG_DIRECTORY_FILE;
    }

    /** 读取输入流全部字节；失败返回 null（钉钉配置导入用） */
    public static byte[] readAllBytes(InputStream inputStream) {
        if (inputStream == null) {
            return null;
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = inputStream.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
            return null;
        }
    }

    private static File getConfigDirectoryFile() {
        File configDir = new File(MAIN_DIRECTORY_FILE, "config");
        if (configDir.exists()) {
            if (configDir.isFile()) {
                configDir.delete();
                configDir.mkdirs();
            }
        }
        else {
            configDir.mkdirs();
        }
        return configDir;
    }
    
    public static File getUserConfigDirectoryFile(String userId) {
        File configDir = getUserDataDirectoryFile(userId);
        if (configDir.exists()) {
            if (configDir.isFile()) {
                configDir.delete();
                configDir.mkdirs();
            }
        }
        else {
            configDir.mkdirs();
        }
        return configDir;
    }
    
    public static File getDefaultConfigV2File() {
        lastConfigUserId = null;
        return new File(MAIN_DIRECTORY_FILE, "config_v2.json");
    }
    
    public static boolean setDefaultConfigV2File(String json) {
        return write2File(json, new File(MAIN_DIRECTORY_FILE, "config_v2.json"));
    }

    /** 全局配置覆盖层：只保存全局配置页改过的字段，与各账号 config_v2.json 互不整份覆盖。 */
    public static File getGlobalConfigV2File() {
        return new File(MAIN_DIRECTORY_FILE, "global_config_v2.json");
    }

    public static boolean setGlobalConfigV2File(String json) {
        return write2File(json, getGlobalConfigV2File());
    }
    
    public static File getConfigV2File(String userId) {
        if (isSafeUserId(userId)) {
            lastConfigUserId = userId;
        }
        File file = getFile(getUserDataDirectoryFile(userId), "config_v2.json");
        if (!file.exists() && isSafeUserId(userId)) {
            File oldFile = new File(CONFIG_DIRECTORY_FILE, "config_v2-" + userId + ".json");
            if (oldFile.exists()) {
                if (write2File(readFromFile(oldFile), file)) {
                    oldFile.delete();
                }
                else {
                    file = oldFile;
                }
            }
        }
        return file;
    }
    
    public static boolean setConfigV2File(String userId, String json) {
        return write2File(json, getFile(getUserDataDirectoryFile(userId), "config_v2.json"));
    }
    
    public static File getTokenConfigFile() {
        return new File(MAIN_DIRECTORY_FILE, "token_config.json");
    }

    /**
     * 宿主私有目录 sesame-F（与共享目录同名，仅宿主可读写）。必须在读令牌前调用：
     * 未初始化时 {@link #getHttpTokenFile()} 直接抛错而不回退共享目录——那里的令牌等于公开。
     */
    public static void initPrivateDirectory(Context context) {
        if (privateDirectoryFile != null || context == null) {
            return;
        }
        initSharedStorage(context);
        File dir = new File(context.getFilesDir(), CONFIG_DIRECTORY_NAME);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.error("私有目录创建失败：" + dir);
            return;
        }
        privateDirectoryFile = dir;
    }

    /** 共享目录是否可用（false=已降级到宿主私有目录，模块界面读不到宿主侧新数据） */
    public static boolean isSharedStorageUsable() {
        return sharedStorageUsable;
    }

    /**
     * 探测共享目录可读写性，不可用时降级到宿主私有目录。
     *
     * <p>Android 17 上宿主进程拿不到「所有文件访问」时，{@code Android/media/<宿主>/sesame-F}
     * 会被 MediaProvider 判为不可访问：能建出 0 字节占位文件，但读写既有文件全部抛
     * {@code FileNotFoundException}（日志里表现为 config_common.json 没有读取权限）。
     * 这里用「建目录 → 写探针 → 回读 → 删除」做一次真实探测：
     * 失败就依次改用宿主的外部私有目录、内部私有目录，保证任务与日志至少能落盘。
     */
    public static void initSharedStorage(Context context) {
        if (sharedStorageChecked) {
            return;
        }
        synchronized (FileUtil.class) {
            if (sharedStorageChecked) {
                return;
            }
            sharedStorageChecked = true;
            // 始终探测「真正的共享目录」：本进程可能已经因为上次降级而用着私有目录。
            // 日志目录在类初始化时已经探测过一次，这里直接复用结论，避免开机时重复写盘
            File shared = getMainDirectoryFile();
            Boolean known = hostSharedLogWritable;
            String reason = known == null
                    ? probeWritable(shared)
                    : (known ? null : "共享目录不可写");
            hostSharedLogWritable = reason == null;
            if (reason == null) {
                // 共享目录恢复可用：清掉降级标记；本进程若是从标记的私有目录起步，这里切回去
                deleteFallbackMarker();
                if (!shared.equals(MAIN_DIRECTORY_FILE)) {
                    useDirectory(shared);
                    sharedStorageUsable = true;
                    Log.record("共享目录已恢复，切回：" + shared);
                }
                return;
            }
            Log.error("共享目录不可读写：" + shared + "（" + reason + "）");

            // 部分 ROM 的 Environment 路径带不可见字符，先用 Context 推出规范路径再试一次
            File canonical = canonicalSharedDirectory(context);
            if (canonical != null && !canonical.equals(shared) && probeWritable(canonical) == null) {
                hostSharedLogWritable = true;
                useDirectory(canonical);
                sharedStorageUsable = true;
                Log.record("共享目录已改用规范路径：" + canonical);
                return;
            }

            File fallback = null;
            try {
                File ext = context == null ? null : context.getExternalFilesDir(null);
                if (ext != null) {
                    File candidate = new File(ext, CONFIG_DIRECTORY_NAME);
                    if (probeWritable(candidate) == null) {
                        fallback = candidate;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (fallback == null) {
                try {
                    File inner = context == null ? null : new File(context.getFilesDir(), CONFIG_DIRECTORY_NAME);
                    if (inner != null && probeWritable(inner) == null) {
                        fallback = inner;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (fallback == null) {
                Log.error("私有目录也不可写，配置与日志将无法保存");
                return;
            }
            hostSharedLogWritable = false;
            useDirectory(fallback);
            sharedStorageUsable = false;
            writeFallbackMarker(fallback);
            Log.record("已切换到宿主私有目录：" + fallback + "（共享目录不可用，模块界面将读不到宿主侧新数据）");
        }
    }

    private static void useDirectory(File dir) {
        MAIN_DIRECTORY_FILE = dir;
        CONFIG_DIRECTORY_FILE = getConfigDirectoryFile();
        LOG_DIRECTORY_FILE = getLogDirectoryFile();
    }

    /** 由 Context 的外部目录反推 /storage/emulated/0/Android，再拼出规范的共享目录 */
    private static File canonicalSharedDirectory(Context context) {
        try {
            File ext = context == null ? null : context.getExternalFilesDir(null);
            // …/Android/data/<包名>/files → …/Android/data → …/Android
            File android = ext == null ? null : ext.getParentFile() == null ? null
                    : ext.getParentFile().getParentFile() == null ? null
                    : ext.getParentFile().getParentFile().getParentFile();
            if (android == null) {
                return null;
            }
            return new File(new File(new File(android, "media"), ClassUtil.PACKAGE_NAME), CONFIG_DIRECTORY_NAME);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 降级标记：记录私有目录绝对路径，供下次启动在 Log 初始化前直接采用 */
    private static File getFallbackMarkerFile() {
        try {
            int userId = android.os.Process.myUid() / 100000;
            File dir = new File("/data/user/" + userId + "/" + ClassUtil.PACKAGE_NAME + "/files/" + CONFIG_DIRECTORY_NAME);
            return new File(dir, "storage_fallback.txt");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeFallbackMarker(File dir) {
        try {
            File marker = getFallbackMarkerFile();
            if (marker != null) {
                write2File(dir.getAbsolutePath(), marker);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void deleteFallbackMarker() {
        try {
            File marker = getFallbackMarkerFile();
            if (marker != null && marker.exists()) {
                marker.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 启动时确定主目录：有降级标记且目录可用就直接用私有目录，否则用共享目录 */
    private static File resolveMainDirectory() {
        try {
            File marker = getFallbackMarkerFile();
            if (marker != null && marker.exists()) {
                String path = readFromFile(marker).trim();
                if (!path.isEmpty()) {
                    File dir = new File(path);
                    if (dir.isDirectory() || dir.mkdirs()) {
                        return dir;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return getMainDirectoryFile();
    }

    /** 返回 null 表示可读写，否则返回失败原因 */
    private static String probeWritable(File dir) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return "无法创建目录";
            }
            File probe = new File(dir, ".write_probe");
            probe.delete();
            if (!probe.createNewFile()) {
                return "无法创建文件";
            }
            if (!write2File("ok", probe)) {
                return "无法写入";
            }
            String back = readFromFile(probe);
            probe.delete();
            if (!"ok".equals(back.trim())) {
                return "回读失败";
            }
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    /** 本地 HTTP 鉴权令牌：首次启动随机生成，之后复用（硬编码会随 APK 分发泄漏） */
    public static File getHttpTokenFile() {
        File dir = privateDirectoryFile;
        if (dir == null) {
            throw new IllegalStateException("私有目录尚未初始化，拒绝在共享目录读写令牌");
        }
        return new File(dir, "http_token.txt");
    }

    /** 迁移前令牌所在的共享路径：兼容期只写副本，不再作为读取来源 */
    public static File getLegacyHttpTokenFile() {
        return new File(MAIN_DIRECTORY_FILE, "http_token.txt");
    }
    
    public static boolean setTokenConfigFile(String json) {
        return write2File(json, new File(MAIN_DIRECTORY_FILE, "token_config.json"));
    }
    
    /** 账号序号映射（uid -> N）：首次出现时分配并持久化，只增不改，保证日志与配置页的「账号N」指向同一账号 */
    public static File getAccountIndexFile() {
        return getFile(MAIN_DIRECTORY_FILE, "accountIndex.json");
    }
    
    public static File getSelfIdFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "self.json");
    }
    
    public static File getFriendIdMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "friend.json");
    }

    public static File getGameSpecsFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "gameSpecs.json");
    }
    
    public static File runtimeInfoFile(String userId) {
        return ensureFileExists(getFile(getUserDataDirectoryFile(userId), "runtimeInfo.json"));
    }
    
    public static File getCooperationIdMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "cooperation.json");
    }
    
    public static File getVitalityBenefitIdMap(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "vitalityBenefit.json");
    }
    
    public static File getGameCenterMallItemMap(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "gameCenterMallItem.json");
    }
    
    public static File getFarmOrnamentsIdMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "farmOrnaments.json");
    }
    
    public static File getMemberBenefitIdMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "memberBenefit.json");
    }

    public static File getMemberBenefitDetailMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "memberBenefitDetail.json");
    }
    
    public static File getPromiseSimpleTemplateIdMapFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "promiseSimpleTemplate.json");
    }
    
    /**
     * 账号数据目录；userId 为空或不合法时回退主目录：既避免 {@code new File(dir, null)} 抛 NPE，
     * 也防止 {@code ..} 拼出目录之外的路径。
     */
    private static File getUserDataDirectoryFile(String userId) {
        if (!isSafeUserId(userId)) {
            return MAIN_DIRECTORY_FILE;
        }
        return new File(CONFIG_DIRECTORY_FILE, userId);
    }

    /** uid 能否安全用作目录名（空 uid 表示「默认」配置，走主目录回退） */
    private static boolean isSafeUserId(String userId) {
        return userId != null && USER_ID_PATTERN.matcher(userId).matches();
    }

    /**
     * 取文件助手：路径同名处若被历史脏数据占成目录，先删掉再返回。
     * <p>⚠️ 方法体必须自己 {@code new File(...)}，改成调用自身会立刻 StackOverflowError。
     */
    private static File getFile(File dir, String name) {
        File file = new File(dir, name);
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /**
     * 运行时/日志文件首次使用时落地空文件，否则后续追加会失败。
     * <p>⚠️ 同理必须自己做 exists/createNewFile，不能改成调用自身。
     */
    private static File ensureFileExists(File file) {
        if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (Throwable t) {
                // 建不出空文件不致命（后续写入会各自报错），但要留痕，否则只看到「写不进去」
                Log.debug(TAG + " 建文件失败: " + file.getName() + " " + t);
            }
        }
        return file;
    }

    public static File getStatusFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "status.json");
    }
    
    /**
     * 账号维度的统计文件；userId 为空时回退主目录。
     * <p>必须按账号分文件，否则切号会把上一个账号的日/月值带过来。
     */
    public static File getStatisticsFile(String userId) {
        return getFile(getUserDataDirectoryFile(userId), "statistics.json");
    }

    /** 未按账号分目录的旧统计文件：只作一次性迁移的来源，迁完不再使用 */
    public static File getLegacyStatisticsFile() {
        return getFile(MAIN_DIRECTORY_FILE, "statistics.json");
    }

    /** 已有统计文件的账号 uid（按目录名排序）；也用于判断旧的全局文件还能否当迁移来源 */
    public static List<String> listAccountStatisticsUids() {
        List<String> uids = new ArrayList<>();
        File[] dirs = CONFIG_DIRECTORY_FILE.listFiles();
        if (dirs == null) {
            return uids;
        }
        Arrays.sort(dirs, Comparator.comparing(File::getName));
        for (File dir : dirs) {
            if (dir.isDirectory() && new File(dir, "statistics.json").exists()) {
                uids.add(dir.getName());
            }
        }
        return uids;
    }
    
    public static File getTreeIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "tree.json");
    }
    
    public static File getReserveIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "reserve.json");
    }
    
    public static File getAnimalIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "animal.json");
    }
    
    public static File getMarathonIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "marathon.json");
    }
    
    public static File getNewAncientTreeIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "newAncientTree.json");
    }
    
    public static File getPlantSceneIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "PlantScene.json");
    }
    
    public static File getrpcRequestMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "rpcRequest.json");
    }
    
    public static File getBeachIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "beach.json");
    }
    
    public static File getForestHuntIdMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "ForestHunt.json");
    }
    
    public static File getMemberCreditSesameTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "MemberCreditSesameTask.json");
    }
    
    public static File getAntForestVitalityTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntForestVitalityTask.json");
    }
    
    public static File getAntForestHuntTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntForestHuntTask.json");
    }
    
    public static File getMonopolyTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "MonopolyTask.json");
    }
    
    public static File getAntFarmDoFarmTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntFarmDoFarmTask.json");
    }
    
    public static File getAntFarmDrawMachineTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntFarmDrawMachineTask.json");
    }

    public static File getAntKitchenTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntKitchenTask.json");
    }

    public static File getAntDodoTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntDodoTask.json");
    }

    public static File getAntOceanAntiepTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntOceanAntiepTask.json");
    }

    public static File getAntOceanFishBlackListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntOceanFishBlack.json");
    }
    
    public static File getAntOrchardTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntOrchardTask.json");
    }

    public static File getOrchardChouChouLeTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "OrchardChouChouLeTask.json");
    }

    public static File getWelfareFundTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "WelfareFundTask.json");
    }

    public static File getGoldTicketTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "GoldTicketTask.json");
    }

    public static File getGoldenBeansTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "GoldenBeansTask.json");
    }

    public static File getGoldenBeansMallItemMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "GoldenBeansMallItem.json");
    }

    /**
     * 游戏任务收集表（MiniGameTaskListMap），所有账号共用：
     * key=任务名[描述]，value=出现过的任务列表类集合。
     */
    public static File getMiniGameTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "MiniGameTask.json");
    }

    /**
     * 游戏任务收集表的图标缓存（key=任务名[描述]，value=图标地址），与 MiniGameTask.json 平级。
     */
    public static File getMiniGameTaskIconMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "MiniGameTaskIcon.json");
    }

    /** 游戏任务适配表（MiniGameTaskTable），与 MiniGameTask.json 平级；缺失/损坏时由默认表重建。 */
    public static File getMiniGameTaskTableFile() {
        return getFile(MAIN_DIRECTORY_FILE, "MiniGameTaskTable.json");
    }
    
    /** 自动拉黑记录（含日期），用于"超期自动解禁重试" */
    public static File getAutoBlackListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AutoBlackList.json");
    }
    
    public static File getAntStallTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntStallTask.json");
    }
    
    public static File getAntSportsTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntSportsTask.json");
    }

    public static File getPathThemeMapListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "PathThemeMapList.json");
    }
    
    public static File getAntMemberTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntMemberTask.json");
    }

    public static File getAntMemberAdTaskListMapFile() {
        return getFile(MAIN_DIRECTORY_FILE, "AntMemberAdTask.json");
    }
    
    public static File getExportedStatisticsFile() {
        String storageDirStr = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) + File.separator + CONFIG_DIRECTORY_NAME;
        File storageDir = new File(storageDirStr);
        if (!storageDir.exists()) {
            storageDir.mkdirs();
        }
        File exportedStatisticsFile = getFile(storageDir, "statistics.json");
        return exportedStatisticsFile;
    }
    
    public static File getFriendWatchFile() {
        File friendWatchFile = getFile(MAIN_DIRECTORY_FILE, "friendWatch.json");
        return friendWatchFile;
    }

    /** 按账号隔离的好友统计文件：sesame-F/config/<userId>/friendWatch.json */
    public static File getFriendWatchFile(String userId) {
        File file = getAccountDataFile(userId, "friendWatch.json");
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }

    /** 当前运行账号；UI 进程回退到 ConfigV2 最近加载的账号，不使用其它账号的数据兜底。 */
    public static String getCurrentDataUserId() {
        String uid = io.github.daqinshihuang.sesame.util.idMap.UserIdMap.getCurrentUid();
        if (isSafeUserId(uid)) {
            return uid;
        }
        return isSafeUserId(lastConfigUserId) ? lastConfigUserId : "";
    }

    /** 账号私有数据文件；未识别账号使用独立的 default 目录，绝不写上游的全局文件。 */
    public static File getAccountDataFile(String userId, String name) {
        File dir = isSafeUserId(userId)
                ? getUserDataDirectoryFile(userId) : new File(CONFIG_DIRECTORY_FILE, "default");
        return getFile(dir, name);
    }

    private static File getCurrentAccountDataFile(String name) {
        return getAccountDataFile(getCurrentDataUserId(), name);
    }

    public static File getFriendCleanupFile() {
        return getCurrentAccountDataFile("friendCleanup.json");
    }

    public static File getFriendCleanupFile(String userId) {
        return getAccountDataFile(userId, "friendCleanup.json");
    }

    public static File getFriendAddCandidatesFile() {
        return getCurrentAccountDataFile("friendAddCandidates.json");
    }

    public static File getFriendAddCandidatesFile(String userId) {
        return getAccountDataFile(userId, "friendAddCandidates.json");
    }

    public static File getFriendAddStateFile() {
        return getCurrentAccountDataFile("friendAddState.json");
    }

    public static File getFriendAddStateFile(String userId) {
        return getAccountDataFile(userId, "friendAddState.json");
    }

    public static File getFriendGroupListFile() {
        return getCurrentAccountDataFile("friendGroupList.json");
    }

    public static File getFriendGroupListFile(String userId) {
        return getAccountDataFile(userId, "friendGroupList.json");
    }

    public static File getWuaFile() {
        if (wuaFile == null) {
            wuaFile = new File(MAIN_DIRECTORY_FILE, "wua.list");
        }
        return wuaFile;
    }
    
    public static File exportFile(File file) {
        String exportDirStr = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) + File.separator + CONFIG_DIRECTORY_NAME;
        File exportDir = new File(exportDirStr);
        if (!exportDir.exists()) {
            exportDir.mkdirs();
        }
        File exportFile = getFile(exportDir, file.getName());
        if (FileUtil.copyTo(file, exportFile)) {
            return exportFile;
        }
        return null;
    }
    
    public static File getCityCodeFile() {
        if (cityCodeFile == null) {
            cityCodeFile = getFile(MAIN_DIRECTORY_FILE, "cityCode.json");
        }
        return cityCodeFile;
    }
    
    /**
     * 某类日志的所有分段文件（按文件名升序＝时间升序）。
     * <p>日志按「1 小时 / 4MB」切段，文件名形如 {@code forest.20261208-201012.345.log}；
     * 旧版单日文件 {@code forest.2026-12-08.log} 也一并返回，便于过渡期继续查看。
     */
    public static List<File> getLogFiles(String prefix) {
        List<File> result = new ArrayList<>();
        File[] files = LOG_DIRECTORY_FILE.listFiles();
        if (files == null) {
            return result;
        }
        String head = prefix + ".";
        for (File file : files) {
            String name = file.getName();
            if (file.isFile() && name.startsWith(head) && name.endsWith(".log")) {
                result.add(file);
            }
        }
        result.sort(Comparator.comparing(File::getName));
        return result;
    }

    /** 某类日志的最新分段；还没有任何日志时返回 null（不创建空文件） */
    public static File getLatestLogFile(String prefix) {
        List<File> files = getLogFiles(prefix);
        return files.isEmpty() ? null : files.get(files.size() - 1);
    }
    public static void clearLog() {
        File[] files = LOG_DIRECTORY_FILE.listFiles();
        if (files == null) {
            return;
        }
        // 保留天数：注入进程与模块 App 共用同一份 appConfig.json，未加载时取默认 3 天
        int keepDays = 3;
        try {
            Integer configured = io.github.daqinshihuang.sesame.data.AppConfig.INSTANCE.getLogKeepDays();
            if (configured != null && configured > 0) {
                keepDays = configured;
            }
        } catch (Throwable ignored) {
            // 配置未初始化或异常时按默认 3 天清理
        }
        long cutoffMillis = System.currentTimeMillis() - (long) keepDays * 24 * 60 * 60_000L;
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            // 单文件失控（旧版单日文件可能涨到几十 MB）时优先清掉
            if (file.length() >= 104_857_600L) {
                safeDelete(file);
                continue;
            }
            // 分段名 forest.20261208-201012.345.log / 旧名 forest.2026-12-08.log：
            // 日期在第一个点之后。此前误把前缀当日期解析，导致所有非当天日志被直接删除
            Date fileDate = parseLogFileDate(file.getName());
            if (fileDate == null || fileDate.getTime() >= cutoffMillis) {
                // 解析不出日期的一律不删，避免误删同目录的其它文件
                continue;
            }
            safeDelete(file);
        }
        // 清理被遗弃的 0 字节分段：进程被杀 / 冷启动新建文件后未落盘的空壳，
        // 超过宽限期仍为 0B 说明不会再有写入，直接删掉，避免目录里堆几十个空文件。
        // 宽限期 3 分钟：正在写的文件每条都会 flush，不可能长时间保持 0B。
        long zeroGraceMillis = System.currentTimeMillis() - 3 * 60_000L;
        for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".log")) {
                continue;
            }
            if (file.length() != 0L || file.lastModified() >= zeroGraceMillis) {
                continue;
            }
            safeDelete(file);
        }
    }

    private static void safeDelete(File file) {
        try {
            file.delete();
        } catch (Exception e) {
            Log.printStackTrace(e);
        }
    }

    /** 从日志文件名解析起始日期；新命名带毫秒，旧命名只有年月日 */
    private static Date parseLogFileDate(String name) {
        int dot = name.indexOf('.');
        if (dot <= 0 || dot + 1 >= name.length()) {
            return null;
        }
        String stamp = name.substring(dot + 1);
        if (stamp.endsWith(".log")) {
            stamp = stamp.substring(0, stamp.length() - 4);
        }
        try {
            if (stamp.length() >= 9 && stamp.charAt(8) == '-') {
                return new SimpleDateFormat("yyyyMMdd-HHmmss.SSS", Locale.US).parse(stamp);
            }
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(stamp);
        } catch (Throwable ignored) {
            return null;
        }
    }
    
    public static String readFromFile(File f) {
        if (!f.exists()) {
            return "";
        }
        if (!f.canRead()) {
            try {
                Toast.show(f.getName() + "没有读取权限！", true);
            } catch (Throwable t) {
                // LSPosed 未注入时（独立 APP 模式）XposedModule 不可用，忽略 Toast 报错
            }
            return "";
        }
        StringBuilder result = new StringBuilder();
        try (InputStreamReader isr = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            char[] chs = new char[1024];
            int len;
            while ((len = isr.read(chs)) >= 0) {
                result.append(chs, 0, len);
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        return result.toString();
    }
    
    public static boolean write2File(String s, File f) {
        // 只对"已存在"的文件做可写性检查：File.canWrite() 对不存在的路径恒为 false
        // （access() 返回 ENOENT），无条件检查会让所有新文件都写不出来并误报没有写入权限。
        if (f.exists() && !f.canWrite()) {
            try {
                Toast.show(f.getAbsoluteFile() + "没有写入权限！", true);
            } catch (Throwable t) {
                // 「没有写入权限」已由返回 false 传达，Toast 失败只做低优先级留痕
                Log.debug("Toast 提示失败(没有写入权限): " + t);
            }
            return false;
        }
        if (f.isDirectory()) {
            f.delete();
        }
        f.getParentFile().mkdirs();
        // 临时文件名带上进程/线程/纳秒：模块 App 与注入进程可能同时写同一个文件，
        // 固定名 tmp 会被两方交叉写入，替换后得到的是损坏的目标文件
        File tmpFile = new File(f.getParentFile(), f.getName() + ".tmp"
                + android.os.Process.myPid() + "-" + Thread.currentThread().getId() + "-" + System.nanoTime());
        boolean written = false;
        boolean success = false;
        try {
            OutputStreamWriter osw = new OutputStreamWriter(new FileOutputStream(tmpFile), StandardCharsets.UTF_8);
            try {
                osw.write(s);
                osw.flush();
                written = true;
            } finally {
                try {
                    osw.close();
                } catch (Throwable t) {
                    // 关闭失败说明数据可能没落全，按失败处理（原文件不动）
                    written = false;
                    Log.printStackTrace(TAG, t);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        if (written) {
            // rename() 自身就能原子覆盖目标文件，**不要先删原文件**：
            // 删除与重命名之间目标处于"不存在"状态，此刻进程被杀就等于配置丢了
            success = tmpFile.renameTo(f);
            if (!success) {
                // renameTo 在个别挂载点上会失败：退回 REPLACE_EXISTING
                // （不带 ATOMIC_MOVE —— 不支持原子移动的文件系统会直接抛异常）
                try {
                    java.nio.file.Files.move(tmpFile.toPath(), f.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    success = true;
                } catch (Throwable t) {
                    Log.printStackTrace(TAG, t);
                }
            }
        }
        if (!success && tmpFile.exists()) {
            // 替换失败：删掉临时文件，保留原文件（原实现是先删原文件，两次都失败就啥都不剩）
            tmpFile.delete();
        }
        return success;
    }
    
    public static boolean append2File(String s, File f) {
        if (f.exists() && !f.canWrite()) {
            try {
                Toast.show(f.getAbsoluteFile() + "没有写入权限！", true);
            } catch (Throwable t) {
                // 「没有写入权限」已由返回 false 传达，Toast 失败只做低优先级留痕
                Log.debug("Toast 提示失败(没有写入权限): " + t);
            }
            return false;
        }
        boolean success = false;
        OutputStreamWriter osw = null;
        try {
            osw = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8);
            osw.append(s);
            osw.flush();
            success = true;
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
        close(osw);
        return success;
    }
    
    public static boolean copyTo(File source, File dest) {
        try (FileInputStream fis = new FileInputStream(source);
             FileOutputStream fos = new FileOutputStream(createFile(dest))) {
            FileChannel inputChannel = fis.getChannel();
            FileChannel outputChannel = fos.getChannel();
            outputChannel.transferFrom(inputChannel, 0, inputChannel.size());
            return true;
        }
        catch (IOException e) {
            Log.printStackTrace(e);
        }
        return false;
    }
    
    public static boolean streamTo(InputStream source, OutputStream dest) {
        try {
            byte[] b = new byte[1024];
            int length;
            while ((length = source.read(b)) > 0) {
                dest.write(b, 0, length);
                dest.flush();
            }
            return true;
        }
        catch (IOException e) {
            Log.printStackTrace(e);
        }
        finally {
            try {
                if (source != null) {
                    source.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
            try {
                if (dest != null) {
                    dest.close();
                }
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
        }
        return false;
    }
    
    public static void close(Closeable c) {
        try {
            if (c != null) {
                c.close();
            }
        }
        catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }
    
    public static File createFile(File file) {
        if (file.exists() && file.isDirectory()) {
            if (!file.delete()) {
                return null;
            }
        }
        if (!file.exists()) {
            try {
                File parentFile = file.getParentFile();
                if (parentFile != null) {
                    parentFile.mkdirs();
                }
                if (!file.createNewFile()) {
                    return null;
                }
            }
            catch (Exception e) {
                Log.printStackTrace(e);
                return null;
            }
        }
        return file;
    }
    
    public static File createDirectory(File file) {
        if (file.exists() && file.isFile()) {
            if (!file.delete()) {
                return null;
            }
        }
        if (!file.exists()) {
            try {
                if (!file.mkdirs()) {
                    return null;
                }
            }
            catch (Exception e) {
                Log.printStackTrace(e);
                return null;
            }
        }
        return file;
    }
    
    public static Boolean clearFile(File file) {
        if (file.exists()) {
            OutputStreamWriter fileWriter = null;
            try {
                fileWriter = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
                fileWriter.write("");
                fileWriter.flush();
                return true;
            }
            catch (IOException e) {
                Log.printStackTrace(e);
            }
            finally {
                try {
                    if (fileWriter != null) {
                        fileWriter.close();
                    }
                }
                catch (IOException e) {
                    Log.printStackTrace(e);
                }
            }
        }
        return false;
    }
    
    /**
     * 清空某类日志：截断该类所有日期文件，保留文件本身以免破坏已打开的句柄。
     * @param logName runtime/record/forest/farm/other/debug/error
     */
    public static void clearLog(String logName) {
        try {
            File[] files = LOG_DIRECTORY_FILE.listFiles();
            if (files == null) {
                return;
            }
            for (File f : files) {
                if (f.isFile() && f.getName().startsWith(logName + ".")) {
                    clearFile(f);
                }
            }
        } catch (Throwable t) {
            Log.debug(TAG + " 清空日志失败: " + logName + " " + t);
        }
    }

    public static Boolean deleteFile(File file) {
        if (!file.exists()) {
            return false;
        }
        if (file.isFile()) {
            return file.delete();
        }
        File[] files = file.listFiles();
        if (files == null) {
            return file.delete();
        }
        for (File innerFile : files) {
            deleteFile(innerFile);
        }
        return file.delete();
    }

    // ===== Sesame-F 融合补回（GR 能力，byff 未包含） =====
    public static File getAntFarmChickenChefTaskListMapFile() {
        return fusionMapFile("AntFarmChickenChefTask.json");
    }

    // ===== Sesame-F 融合补回（GR 能力，byff 未包含） =====

    public static File getAntOrchardDrawTaskListMapFile() {
        return fusionMapFile("AntOrchardDrawTask.json");
    }

    /** Sesame-F 融合补回：GR 各类 Map 文件统一存放路径 */
    private static File fusionMapFile(String name) {
        File file = new File(getMainDirectoryFile(), name);
        if (file.exists() && file.isDirectory()) {
            file.delete();
        }
        return file;
    }
}
