
package io.github.daqinshihuang.sesame.hook;

import java.net.BindException;

import io.github.daqinshihuang.sesame.util.Log;
import fi.iki.elonen.NanoHTTPD;

/**
 * HTTP服务管理器（单例模式）
 * 对应原Kotlin的ModuleHttpServerManager，负责控制HTTP服务的启动/停止，仅允许主进程启动
 */
public class ModuleHttpServerManager {
    // 日志标签（对应Kotlin的const val）
    private static final String TAG = "ModuleHttpServerManager";
    // 单例实例（Java饿汉式单例，保证线程安全）
    private static final ModuleHttpServerManager INSTANCE = new ModuleHttpServerManager();
    /** 首选端口被占用时依次尝试的备用端口：模块 App 会按这三个候选探测 */
    private static final int[] FALLBACK_PORTS = {18081, 18082};
    // 持有HTTP服务器实例（对应Kotlin的var server: ModuleHttpServer?）
    private ModuleHttpServer server;
    /** 实际监听端口（0 表示未启动），供配对回包告诉模块 App */
    private int listeningPort;
    /** 端口占用是否已在运行日志提示（避免每次 hook 初始化都重复记录） */
    private static volatile boolean bindFailedLogged = false;
    
    /**
     * 私有构造方法（禁止外部实例化，保证单例）
     */
    private ModuleHttpServerManager() {}
    
    /**
     * 获取单例实例
     * @return ModuleHttpServerManager唯一实例
     */
    public static ModuleHttpServerManager getInstance() {
        return INSTANCE;
    }
    
    /**
     * 启动服务（如果尚未启动，同步方法保证线程安全）
     * <p>首选端口被其它应用占用时自动改用备用端口：本地调试服务属可选功能，
     * 但模块 App 拉宿主日志离不开它，固定 8080 会因一次占用永久失效。
     *
     * @param port 首选监听端口
     * @param secretToken 鉴权令牌
     * @param currentProcessName 当前进程名
     * @param mainProcessName 主进程包名
     * @return 实际监听端口；未启动返回 0
     */
    public synchronized int startIfNeeded(int port, String secretToken,
                                          String currentProcessName, String mainProcessName) {
        // 1. 安全检查：仅主进程允许启动，避免多进程抢占端口
        if (currentProcessName == null || mainProcessName == null ||
            !currentProcessName.equals(mainProcessName)) {
            return 0;
        }
        
        // 2. 检查服务是否已运行，已运行则跳过
        if (server != null && server.isAlive()) {
            return listeningPort;
        }
        
        // 3. 启动逻辑：先停旧服务，再按「首选 → 备用」依次尝试
        stop(); // 先停止旧实例（如果存在）
        int[] candidates = new int[FALLBACK_PORTS.length + 1];
        candidates[0] = port;
        System.arraycopy(FALLBACK_PORTS, 0, candidates, 1, FALLBACK_PORTS.length);
        for (int candidate : candidates) {
            if (candidate <= 0) {
                continue;
            }
            try {
                ModuleHttpServer newServer = new ModuleHttpServer(candidate, secretToken);
                // 启动NanoHTTPD：参数1=读取超时，参数2=是否异步启动（同步启动才能在这里捕获端口占用）
                newServer.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
                server = newServer;
                listeningPort = candidate;
                bindFailedLogged = false;
                if (candidate != port) {
                    Log.record("HTTP 服务改用端口 " + candidate + "#" + port + " 已被占用");
                }
                return candidate;
            } catch (BindException e) {
                // 该端口被其它应用/残留实例占用：换下一个候选
            } catch (Exception e) {
                Log.printStackTrace("HTTP 服务启动失败", e);
                return 0;
            }
        }
        // 所有候选都被占用：异常日志不刷栈，运行日志只提示一次
        if (!bindFailedLogged) {
            bindFailedLogged = true;
            // 用「未启动」而不是「失败」：本地调试服务属可选功能，端口被占用时功能不可用但不影响主流程
            Log.record("HTTP 服务未启动#端口 " + port + " 与备用端口 " + FALLBACK_PORTS[0] + "/"
                    + FALLBACK_PORTS[1] + " 均被占用，本地调试与日志拉取不可用（可检查其它应用是否占用这些端口）");
        }
        return 0;
    }
    
    /**
     * 停止服务（同步方法保证线程安全）
     */
    public synchronized void stop() {
        try {
            if (server != null) {
                server.stop();
                server = null;
                listeningPort = 0;
                Log.record("HTTP 服务已停止");
            }
        } catch (Exception e) {
            Log.printStackTrace("停止服务异常", e);
        }
    }
}