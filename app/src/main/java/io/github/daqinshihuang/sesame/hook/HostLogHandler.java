package io.github.daqinshihuang.sesame.hook;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import fi.iki.elonen.NanoHTTPD;
import io.github.daqinshihuang.sesame.util.FileUtil;
import io.github.daqinshihuang.sesame.util.Log;

/**
 * 宿主日志接口：Android 17 上宿主把日志写进自己的私有目录（files/sesame-F/log），
 * 模块 App 读不到，日志页经这里按「文件名 + 偏移」增量拉取。
 * <p>三个动作共用本类，{@code op} 在构造时固定：
 * <ul>
 *   <li>{@code list}：列出日志文件名、大小、修改时间，并说明日志是否已改到私有目录；</li>
 *   <li>{@code tail}：从 offset 起返回一段原始字节，单次上限 {@link #MAX_CHUNK}；</li>
 *   <li>{@code clear}：截断某个前缀的全部日志（保留文件，避免破坏写入端已打开的句柄）。</li>
 * </ul>
 * 令牌校验沿用 {@link BaseHandler}：没有令牌一律 401。
 */
public class HostLogHandler extends BaseHandler {
    private static final String TAG = "HostLogHandler";
    /** 文件名白名单：只允许本模块生成的分段名，挡住路径穿越 */
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,80}\\.log");
    private static final Pattern SAFE_PREFIX = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    /** 单次返回上限：App 侧分多次拉完，避免一次把几十 MB 的日志塞进内存 */
    private static final int MAX_CHUNK = 512 * 1024;
    private final String op;

    public HostLogHandler(String secretToken, String op) {
        super(secretToken);
        this.op = op;
    }

    @Override
    protected NanoHTTPD.Response onGet(NanoHTTPD.IHTTPSession session) {
        if ("list".equals(op)) {
            return list();
        }
        if ("tail".equals(op)) {
            return tail(session);
        }
        return methodNotAllowed();
    }

    @Override
    protected NanoHTTPD.Response onPost(NanoHTTPD.IHTTPSession session, String body) {
        // clear 会改宿主文件，只接受 POST：链接预取/扫描不会误触发
        if ("clear".equals(op)) {
            return clear(session);
        }
        return methodNotAllowed();
    }

    private NanoHTTPD.Response list() {
        List<Map<String, Object>> items = new ArrayList<>();
        File dir = FileUtil.LOG_DIRECTORY_FILE;
        File[] files = dir == null ? null : dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (!file.isFile() || !file.getName().endsWith(".log")) {
                    continue;
                }
                Map<String, Object> item = new HashMap<>();
                item.put("name", file.getName());
                item.put("size", file.length());
                item.put("time", file.lastModified());
                items.add(item);
            }
        }
        items.sort(Comparator.comparing(item -> String.valueOf(item.get("name"))));
        Map<String, Object> data = new HashMap<>();
        data.put("status", "ok");
        // private=false 表示日志仍在共享目录：模块 App 直接读共享目录即可，不要再镜像一份
        data.put("private", FileUtil.isLogDirectoryPrivate());
        data.put("files", items);
        return ok(data);
    }

    private NanoHTTPD.Response tail(NanoHTTPD.IHTTPSession session) {
        Map<String, String> params = session.getParms();
        String name = params.get("name");
        if (name == null || !SAFE_NAME.matcher(name).matches()) {
            return badRequest("非法文件名");
        }
        File dir = FileUtil.LOG_DIRECTORY_FILE;
        File file = dir == null ? null : new File(dir, name);
        if (file == null || !file.isFile()) {
            return notFound();
        }
        long offset = parseLong(params.get("offset"), 0L);
        int max = (int) parseLong(params.get("max"), MAX_CHUNK);
        max = Math.max(1, Math.min(max, MAX_CHUNK));
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long size = raf.length();
            long from = Math.min(Math.max(0L, offset), size);
            int len = (int) Math.min(max, size - from);
            byte[] buffer = new byte[len];
            if (len > 0) {
                raf.seek(from);
                raf.readFully(buffer);
            }
            NanoHTTPD.Response response = NanoHTTPD.newFixedLengthResponse(
                    NanoHTTPD.Response.Status.OK, "application/octet-stream",
                    new ByteArrayInputStream(buffer), len);
            // 大小与游标放在响应头：正文是原始字节，偏移必须由宿主给出，App 不能自己猜
            response.addHeader("X-Log-Size", Long.toString(size));
            response.addHeader("X-Log-Offset", Long.toString(from));
            response.addHeader("X-Log-Next", Long.toString(from + len));
            return response;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#tail", t);
            Map<String, Object> data = new HashMap<>();
            data.put("status", "error");
            return json(NanoHTTPD.Response.Status.INTERNAL_ERROR, data);
        }
    }

    private NanoHTTPD.Response clear(NanoHTTPD.IHTTPSession session) {
        String prefix = session.getParms().get("prefix");
        if (prefix == null || !SAFE_PREFIX.matcher(prefix).matches()) {
            return badRequest("非法前缀");
        }
        File dir = FileUtil.LOG_DIRECTORY_FILE;
        File[] files = dir == null ? null : dir.listFiles();
        int cleared = 0;
        if (files != null) {
            String head = prefix + ".";
            for (File file : files) {
                if (!file.isFile() || !file.getName().startsWith(head) || !file.getName().endsWith(".log")) {
                    continue;
                }
                if (FileUtil.clearFile(file)) {
                    cleared++;
                }
            }
        }
        Map<String, Object> data = new HashMap<>();
        data.put("status", "ok");
        data.put("cleared", cleared);
        return ok(data);
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }
}
