package io.github.daqinshihuang.sesame.util;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.daqinshihuang.sesame.ui.HostBridge;

/**
 * 把宿主私有目录里的日志增量拉到模块 App 本地，供日志页与钉钉能量对账读取。
 *
 * <p>Android 17 上宿主写不了共享目录，日志改写到自己的私有目录（议题 #7）；模块 App
 * 读不到那里，只能经宿主主进程的本地 HTTP（{@code /logs/list}、{@code /logs/tail}）
 * 按「文件名 + 已拉取长度」增量取回，落到 {@code files/host_log} 下同名文件。
 * 日志页把这份镜像与共享目录里的历史一起列出来，读日志的既有逻辑完全不用改：
 * 镜像文件就是普通文件，追加式增长也正好命中增量读取器的偏移逻辑。
 *
 * <p>宿主日志仍在共享目录时（{@code private=false}），本类不镜像任何东西，
 * 并清掉以前可能残留的镜像，避免同一份日志在页面上出现两遍。
 */
public final class HostLogSync {
    private static final String TAG = "HostLogSync";
    /** 宿主本地 HTTP 端口候选：与 ModuleHttpServerManager 的「首选 + 备用」一致（8080 常被其它应用占用） */
    private static final int[] PORT_CANDIDATES = {8080, 18081, 18082};
    /** 当前使用的端口（0=未确定）：配对回包带过来的实际端口优先，失败后再轮询候选 */
    private static volatile int port;
    /** 单次请求上限，与宿主侧 /logs/tail 的 MAX_CHUNK 对齐 */
    private static final int CHUNK = 512 * 1024;
    /** 一轮同步最多拉这么多字节，剩下的留给下一轮（约 3 秒一轮） */
    private static final long MAX_PER_SYNC = 4L * 1024 * 1024;
    /** 每个前缀只镜像最新的几个分段：日志页只读尾部预算，更早的历史留在宿主侧导出 */
    private static final int MAX_FILES_PER_PREFIX = 3;
    /** 镜像只保留最近这些天的文件，避免私有目录无限增长 */
    private static final long KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    /** 拉取成功后的最小间隔 */
    private static final long MIN_INTERVAL_MS = 2_000L;
    /** 拉取失败后的退避：宿主没在跑时不必每秒都试 */
    private static final long FAIL_BACKOFF_MS = 15_000L;
    /** 宿主日志仍在共享目录：这段时间内不再探测，也不再镜像 */
    private static final long SHARED_MODE_MS = 5L * 60 * 1000;

    private static Context appContext;
    private static volatile long nextSyncAt;
    private static volatile long sharedModeUntil;

    private HostLogSync() {
    }

    /** 由模块 App 的 Application 在启动时调用一次：同步与读取都要用它的私有目录 */
    public static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    /** 镜像目录：模块 App 自己的私有目录，宿主写不到这里 */
    private static File mirrorDir() {
        Context context = appContext;
        if (context == null) {
            return null;
        }
        return new File(context.getFilesDir(), "host_log");
    }

    /**
     * 某个前缀在当前 App 侧可见的宿主日志镜像（按文件名升序）。
     * <p>宿主日志在共享目录时返回空列表：那边的正本已经由 {@link FileUtil#getLogFiles} 列出。
     */
    public static List<File> files(String prefix) {
        File dir = mirrorDir();
        if (dir == null || prefix == null) {
            return Collections.emptyList();
        }
        File[] list = dir.listFiles();
        if (list == null) {
            return Collections.emptyList();
        }
        List<File> result = new ArrayList<>();
        String head = prefix + ".";
        for (File file : list) {
            if (file.isFile() && file.getName().startsWith(head) && file.getName().endsWith(".log")) {
                result.add(file);
            }
        }
        Collections.sort(result, (a, b) -> a.getName().compareTo(b.getName()));
        return result;
    }

    /** 清空宿主侧的若干类日志，并同步截断本地镜像（宿主没在跑时至少镜像已清） */
    public static synchronized void clear(Collection<String> prefixes) {
        if (prefixes == null) {
            return;
        }
        for (String prefix : prefixes) {
            for (File file : files(prefix)) {
                FileUtil.clearFile(file);
            }
        }
        String token = token();
        if (token == null) {
            return;
        }
        for (String prefix : prefixes) {
            if (prefix == null || prefix.isEmpty()) {
                continue;
            }
            HttpURLConnection connection = null;
            try {
                connection = open("/logs/clear?prefix=" + URLEncoder.encode(prefix, "UTF-8"), token);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.getOutputStream().close();
                connection.getResponseCode();
            } catch (Throwable t) {
                android.util.Log.w(TAG, "clear " + prefix + " failed", t);
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    /**
     * 增量同步若干类日志。内部带节流，可以在日志页每秒的刷新循环里直接调用。
     *
     * @param prefixes 需要镜像的日志前缀（{@code runtime}、{@code forest}、{@code energy} …）
     */
    public static synchronized void sync(Collection<String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < sharedModeUntil || now < nextSyncAt) {
            return;
        }
        String token = token();
        if (token == null) {
            // 还没配对（宿主从未启动过）：不排重试时间，配对成功后下一轮立刻能试
            return;
        }
        JSONArray remote;
        boolean privateLog;
        try {
            JSONObject listed = listRemote(token);
            if (listed == null) {
                // 宿主没回 200：可能只是端口不对（8080 被占用后换过端口），下一轮换个候选再试
                advancePort();
                nextSyncAt = now + FAIL_BACKOFF_MS;
                return;
            }
            privateLog = listed.optBoolean("private", false);
            remote = listed.optJSONArray("files");
        } catch (SecurityException se) {
            // 令牌失效（宿主私有目录被清过/重生成）：丢掉本地令牌，下次进前台会重新配对
            Context context = appContext;
            if (context != null) {
                HostBridge.clearToken(context);
            }
            nextSyncAt = now + FAIL_BACKOFF_MS;
            return;
        } catch (Throwable t) {
            // 连接失败/超时：宿主可能换了端口，下一轮换候选再试
            advancePort();
            nextSyncAt = now + FAIL_BACKOFF_MS;
            return;
        }
        if (!privateLog) {
            // 宿主日志就在共享目录：本 App 有「所有文件访问」，直接读正本，镜像清空防止重复
            dropMirror(prefixes);
            sharedModeUntil = now + SHARED_MODE_MS;
            nextSyncAt = 0L;
            return;
        }
        Set<String> remoteNames = new HashSet<>();
        if (remote != null) {
            for (int i = 0; i < remote.length(); i++) {
                JSONObject item = remote.optJSONObject(i);
                if (item != null) {
                    remoteNames.add(item.optString("name"));
                }
            }
        }
        long budget = MAX_PER_SYNC;
        long cutoff = now - KEEP_MS;
        for (String prefix : prefixes) {
            if (prefix == null || prefix.isEmpty()) {
                continue;
            }
            budget = syncPrefix(prefix, remote, remoteNames, cutoff, budget, token);
            if (budget <= 0) {
                break;
            }
        }
        nextSyncAt = System.currentTimeMillis() + MIN_INTERVAL_MS;
    }

    /** 同步一个前缀；返回剩余预算 */
    private static long syncPrefix(String prefix, JSONArray remote, Set<String> remoteNames,
                                   long cutoff, long budget, String token) {
        if (remote == null) {
            return budget;
        }
        String head = prefix + ".";
        List<JSONObject> candidates = new ArrayList<>();
        for (int i = 0; i < remote.length(); i++) {
            JSONObject item = remote.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String name = item.optString("name");
            if (name.startsWith(head) && name.endsWith(".log")) {
                candidates.add(item);
            }
        }
        candidates.sort((a, b) -> a.optString("name").compareTo(b.optString("name")));
        // 只取最新的几段：更早的分段页面上本来就看不到，徒增传输
        int from = Math.max(0, candidates.size() - MAX_FILES_PER_PREFIX);
        File dir = mirrorDir();
        if (dir == null) {
            return 0L;
        }
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return 0L;
        }
        for (int i = from; i < candidates.size() && budget > 0; i++) {
            JSONObject item = candidates.get(i);
            String name = item.optString("name");
            long size = item.optLong("size", 0L);
            long time = item.optLong("time", 0L);
            if (time > 0 && time < cutoff) {
                continue;
            }
            File target = new File(dir, name);
            if (!target.exists()) {
                // 远端已被清空/刚建出的空文件：不建无意义的本地空壳
                if (size <= 0) {
                    continue;
                }
            }
            long local = target.length();
            if (size < local) {
                // 远端被清空或回退：截断镜像，日志页的增量读取器会据此整份重读
                truncate(target, size);
                local = size;
            }
            while (local < size && budget > 0) {
                int want = (int) Math.min(CHUNK, Math.min(size - local, budget));
                long next = appendFromRemote(token, name, local, want, target);
                if (next <= local) {
                    // 拉不动就放弃这个文件，下轮再试（避免死循环）
                    break;
                }
                budget -= next - local;
                local = next;
            }
            if (time > 0 && target.exists()) {
                target.setLastModified(time);
            }
        }
        // 远端已不存在的镜像（宿主按保留天数清过）一并删掉
        for (File file : files(prefix)) {
            if (!remoteNames.contains(file.getName()) || file.lastModified() < cutoff) {
                if (!file.delete()) {
                    android.util.Log.w(TAG, "delete stale mirror failed: " + file);
                }
            }
        }
        return budget;
    }

    /** 从宿主拉一段追加到镜像；返回新的本地长度（失败返回原长度） */
    private static long appendFromRemote(String token, String name, long offset, int max, File target) {
        HttpURLConnection connection = null;
        try {
            String query = "/logs/tail?name=" + URLEncoder.encode(name, "UTF-8")
                    + "&offset=" + offset + "&max=" + max;
            connection = open(query, token);
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return offset;
            }
            byte[] chunk = readAll(connection.getInputStream(), max);
            if (chunk.length == 0) {
                return offset;
            }
            try (FileOutputStream out = new FileOutputStream(target, true)) {
                out.write(chunk);
                out.flush();
            }
            return offset + chunk.length;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "tail " + name + "@" + offset + " failed", t);
            return offset;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static JSONObject listRemote(String token) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = open("/logs/list", token);
            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                throw new SecurityException("log list unauthorized");
            }
            if (code != HttpURLConnection.HTTP_OK) {
                return null;
            }
            String body = new String(readAll(connection.getInputStream(), 4 * 1024 * 1024), "UTF-8");
            return new JSONObject(body);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static HttpURLConnection open(String path, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port() + path).openConnection();
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(5000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        return connection;
    }

    /** 宿主端口：优先用配对时宿主上报的实际端口，拿不到再按候选顺序试 */
    private static int port() {
        int current = port;
        if (current > 0) {
            return current;
        }
        Context context = appContext;
        int paired = context == null ? 0 : HostBridge.getPort(context);
        port = paired > 0 ? paired : PORT_CANDIDATES[0];
        return port;
    }

    /** 连不上就换下一个候选端口：宿主换过端口后无需重新配对也能恢复拉取 */
    private static void advancePort() {
        int current = port();
        for (int i = 0; i < PORT_CANDIDATES.length; i++) {
            if (PORT_CANDIDATES[i] == current) {
                port = PORT_CANDIDATES[(i + 1) % PORT_CANDIDATES.length];
                return;
            }
        }
        port = PORT_CANDIDATES[0];
    }

    private static byte[] readAll(InputStream input, int limit) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                if (out.size() >= limit) {
                    break;
                }
            }
            return out.toByteArray();
        }
    }

    private static void truncate(File file, long size) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "rw")) {
            raf.setLength(Math.max(0L, size));
        } catch (Throwable t) {
            android.util.Log.w(TAG, "truncate failed: " + file, t);
        }
    }

    /** 删掉这些前缀的全部镜像（宿主日志回到共享目录时用） */
    private static void dropMirror(Collection<String> prefixes) {
        for (String prefix : prefixes) {
            for (File file : files(prefix)) {
                if (!file.delete()) {
                    android.util.Log.w(TAG, "drop mirror failed: " + file);
                }
            }
        }
    }

    private static String token() {
        Context context = appContext;
        if (context == null) {
            return null;
        }
        return HostBridge.getToken(context);
    }
}
