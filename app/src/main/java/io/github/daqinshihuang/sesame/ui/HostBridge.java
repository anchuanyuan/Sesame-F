package io.github.daqinshihuang.sesame.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.security.SecureRandom;

import androidx.core.content.ContextCompat;
import java.util.Locale;

/**
 * 模块 App 与宿主（支付宝进程）之间的唯一通道，只走广播：经 {@code sesame_f.pair.request}
 * 配对拿到令牌，之后每个动作都带令牌并用 {@code setPackage} 定向投给宿主。
 * <p>不走回环 HTTP：127.0.0.1 的 socket 同样要 INTERNET 权限，而本 APK 不申请网络权限。
 */
public final class HostBridge {
    private static final String TAG = "HostBridge";
    private static final String HOST_PACKAGE = "com.eg.android.AlipayGphone";
    private static final String ACTION_PAIR_REQUEST = HOST_PACKAGE + ".sesame_f.pair.request";
    private static final String ACTION_PAIR_RESULT = "io.github.daqinshihuang.sesame.pair.result";
    private static final String ACTION_CONTROL = HOST_PACKAGE + ".sesame_f.control";
    private static final String SP_NAME = "sesame_f_host_bridge";
    private static final String KEY_TOKEN = "token";
    /** 宿主本地 HTTP 的实际端口：8080 被占用时宿主会换备用端口，配对回包会带过来 */
    private static final String KEY_PORT = "http_port";
    /** 配对回包的等待窗口：宿主没在跑时没必要一直挂着 receiver */
    private static final long PAIR_TIMEOUT_MS = 10_000L;

    private HostBridge() {
    }

    /** 读取已配对的令牌；没配对过返回 null（调用方据此引导用户先打开支付宝） */
    public static String getToken(Context context) {
        if (context == null) {
            return null;
        }
        String token = prefs(context).getString(KEY_TOKEN, null);
        return token != null && token.length() == 64 ? token : null;
    }

    public static boolean isPaired(Context context) {
        return getToken(context) != null;
    }

    /** 宿主本地 HTTP 端口；未配对或宿主未上报时返回 0，调用方回退默认 8080 */
    public static int getPort(Context context) {
        if (context == null) {
            return 0;
        }
        int port = prefs(context).getInt(KEY_PORT, 0);
        return port > 0 && port <= 65535 ? port : 0;
    }

    /**
     * 撤销共享目录里的令牌副本（关闭「抓包记录」时）。App 可直接删，不经宿主：宿主侧删除要走
     * {@code reloadConfig} 广播，未配对、宿主未运行或频控命中时都不生效。
     */
    public static void revokeMirrorToken(Context context) {
        if (context == null) {
            return;
        }
        try {
            java.io.File mirror = io.github.daqinshihuang.sesame.util.FileUtil.getLegacyHttpTokenFile();
            if (mirror.exists() && !mirror.delete()) {
                android.util.Log.w(TAG, "revoke mirror token failed: " + mirror);
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "revoke mirror token failed", t);
        }
    }

    /** 忘记令牌：令牌被宿主重置或鉴权一直失败时调用，之后需要重新配对 */
    public static void clearToken(Context context) {
        if (context != null) {
            prefs(context).edit().remove(KEY_TOKEN).apply();
        }
    }

    /** 未配对时发起一次配对；已配对直接返回（幂等，可放心在每次进前台时调用） */
    public static void ensurePaired(Context context) {
        if (context == null || isPaired(context)) {
            return;
        }
        requestPair(context.getApplicationContext());
    }

    /** 主动配对：发随机 challenge，校验宿主定向回包后才落盘，防止别的应用塞假令牌 */
    public static void requestPair(Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        final String challenge = randomHex(16);
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                try {
                    if (!challenge.equals(intent.getStringExtra("challenge"))) {
                        android.util.Log.w(TAG, "pair result challenge mismatch");
                        return;
                    }
                    String token = intent.getStringExtra("token");
                    if (token == null || token.length() != 64) {
                        android.util.Log.w(TAG, "pair result token malformed");
                        return;
                    }
                    prefs(app).edit().putString(KEY_TOKEN, token).apply();
                    int port = intent.getIntExtra("port", 0);
                    if (port > 0 && port <= 65535) {
                        prefs(app).edit().putInt(KEY_PORT, port).apply();
                    }
                    android.util.Log.i(TAG, "paired with host");
                } finally {
                    unregisterQuietly(app, this);
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_PAIR_RESULT);
        try {
            // 宿主在另一个进程，回包必须跨进程接收 ⇒ EXPORTED；低版本由兼容层忽略该参数
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "register pair receiver failed", t);
            return;
        }
        Intent request = new Intent(ACTION_PAIR_REQUEST);
        // 定向：不设包名会被同设备任意应用收到
        request.setPackage(HOST_PACKAGE);
        request.putExtra("challenge", challenge);
        try {
            app.sendBroadcast(request);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "send pair request failed", t);
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> unregisterQuietly(app, receiver), PAIR_TIMEOUT_MS);
    }

    /** 发受控动作，{@code op} 须是宿主白名单里的取值；广播单向，结果只在 status 回包与日志里 */
    public static void send(Context context, String op, String userId, String group, boolean exec) {
        send(context, op, userId, group, null, exec);
    }

    /** 带 data 的重载：扩展页的走路路径 ID 这类参数走这里 */
    public static void send(Context context, String op, String userId, String group, String data,
                            boolean exec) {
        if (context == null || op == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        String token = getToken(app);
        if (token == null) {
            // 还没有令牌：先配对，用户下次操作时通常就通了
            requestPair(app);
            return;
        }
        controlBroadcast(app, op, userId, group, data, exec, token);
    }

    /** 配置推送最小间隔：连点保存时避免连续发大广播 */
    private static volatile long lastConfigPushAt = 0L;
    private static final long CONFIG_PUSH_MIN_INTERVAL_MS = 3000L;

    /** 载荷上限：广播 extras 走 Binder，超过 1MB 会抛 TransactionTooLargeException 把模块自己带崩 */
    private static final int CONFIG_PUSH_MAX_CHARS = 700_000;

    /**
     * 把共享目录里的配置文件整包推给宿主。
     * <p>Android 17 上宿主进程可能完全读写不了 {@code Android/media/<宿主>/sesame-F}
     * （议题 #7），本 App 有「所有文件访问」可以正常读，这里代读后经广播交给宿主，
     * 由宿主写进自己当前可用的目录，配置不再因为存储受限而丢失。
     */
    public static void pushConfig(Context context) {
        if (context == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastConfigPushAt < CONFIG_PUSH_MIN_INTERVAL_MS) {
            return;
        }
        lastConfigPushAt = now;
        final Context app = context.getApplicationContext();
        // 收集与发送都放后台：打开账号配置页会让主界面 onPause 触发这里，
        // 主线程逐个读几十个 json（Android/media 上可能很慢）会卡住界面甚至 ANR。
        new Thread(() -> {
            try {
                org.json.JSONObject files = new org.json.JSONObject();
                int total = collectConfig(io.github.daqinshihuang.sesame.util.FileUtil.MAIN_DIRECTORY_FILE, "", files, 0);
                if (total == 0) {
                    return;
                }
                String payload = files.toString();
                if (payload.length() > CONFIG_PUSH_MAX_CHARS) {
                    // 配置太多时宁可不推：宿主继续用自己目录里的旧配置，也不让广播超限
                    android.util.Log.w(TAG, "push config skipped, payload too large: " + payload.length());
                    return;
                }
                org.json.JSONObject root = new org.json.JSONObject();
                root.put("files", files);
                send(app, "pushConfig", null, null, root.toString(), false);
            } catch (Throwable t) {
                android.util.Log.w(TAG, "push config failed", t);
            }
        }, "Sesame-PushConfig").start();
    }

    /** 收集配置 json：跳过 log/bak 与超大文件，最多三层目录 */
    private static int collectConfig(java.io.File dir, String prefix, org.json.JSONObject out, int depth) {
        if (dir == null || depth > 2) {
            return 0;
        }
        java.io.File[] list = dir.listFiles();
        if (list == null) {
            return 0;
        }
        int count = 0;
        for (java.io.File f : list) {
            String name = f.getName();
            if (f.isDirectory()) {
                if ("log".equals(name) || "bak".equals(name)) {
                    continue;
                }
                count += collectConfig(f, prefix + name + "/", out, depth + 1);
            } else if (name.endsWith(".json")) {
                long len = f.length();
                if (len <= 0 || len > 256 * 1024) {
                    continue;
                }
                String content = io.github.daqinshihuang.sesame.util.FileUtil.readFromFile(f);
                if (content == null || content.isEmpty()) {
                    continue;
                }
                try {
                    out.put(prefix + name, content);
                } catch (org.json.JSONException e) {
                    continue;
                }
                count++;
            }
        }
        return count;
    }

    private static boolean controlBroadcast(Context app, String op, String userId, String group,
                                           String data, boolean exec, String token) {
        try {
            Intent intent = new Intent(ACTION_CONTROL);
            // 必须定向：隐式广播会把带令牌的 Intent 投给所有注册方
            intent.setPackage(HOST_PACKAGE);
            intent.putExtra("token", token);
            intent.putExtra("op", op);
            if (userId != null && !userId.isEmpty()) {
                intent.putExtra("userId", userId);
            }
            if (group != null && !group.isEmpty()) {
                intent.putExtra("group", group);
            }
            if (data != null && !data.isEmpty()) {
                intent.putExtra("data", data);
            }
            if (exec) {
                intent.putExtra("exec", true);
            }
            app.sendBroadcast(intent);
            return true;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "control broadcast " + op + " failed", t);
            return false;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
    }

    private static void unregisterQuietly(Context context, BroadcastReceiver receiver) {
        try {
            context.unregisterReceiver(receiver);
        } catch (Throwable ignored) {
            // 已注销或从未注册成功
        }
    }

    private static String randomHex(int bytes) {
        byte[] raw = new byte[bytes];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte b : raw) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
