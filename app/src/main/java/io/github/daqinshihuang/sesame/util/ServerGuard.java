package io.github.daqinshihuang.sesame.util;

import org.json.JSONObject;
import org.json.JSONArray;

import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.daqinshihuang.sesame.data.RuntimeInfo;

/**
 * 服务端限制闸：把「1009 限流/验证、系统繁忙、400000040 不支持 rpc」从逐次重试改成按类别降频。
 *
 * <p>实机证据（2026-12-12）：一次 1009 由 NewRpcBridge 内部重试 3 次、外层 ThrottleRetry 再重试 3 次，
 * 单次限流实际会发出 9 次请求；当天上午因此弹出 311 个验证弹窗、598 次「人气太旺」。
 *
 * <p>处理原则：
 * <ul>
 *   <li>验证类（请进行验证 / 风险 / 访问被拒绝）：全局限停 30 分钟，下一个 RPC 入口直接结束本轮；
 *       验证弹窗留给用户手动完成，冷却期间不再自动过验证。</li>
 *   <li>限流类（人气太旺 / 请稍后再试）：单次只停止重试；5 分钟内累计 3 次即全局限停 10 分钟。</li>
 *   <li>繁忙类（系统繁忙 / 102 / 服务器正在开小差）：接口级 30 分钟内只记一条日志，不做内部重试。</li>
 *   <li>不支持 rpc（400000040）：接口级 12 小时内只记一条日志，不做内部重试。</li>
 * </ul>
 *
 * <p>限停状态写入 runtimeInfo.json，进程重启后仍然有效。
 */
public final class ServerGuard {

    private static final String TAG = ServerGuard.class.getSimpleName();

    public enum Kind {
        NONE, THROTTLE, VERIFY, BUSY, UNSUPPORTED, NETWORK
    }

    private static final String KEY_UNTIL = "serverGuard.suspendUntil";
    private static final String KEY_KIND = "serverGuard.suspendKind";
    private static final String KEY_INTERFACES = "serverGuard.interfaceCooldown";
    private static final String KEY_BODIES = "serverGuard.interfaceBody";
    private static final String KEY_STREAK = "serverGuard.interfaceStreak";

    /**
     * 验证类只停命中接口。早先这里是全局限停 30 分钟：会员/保险任意一个活动接口要求验证，
     * 森林收取也跟着停，能量到期没人收；实测 13:03–13:28 整段没收能量。
     */
    private static final long VERIFY_INTERFACE_MS = 10 * 60_000L;
    private static final long THROTTLE_SUSPEND_MS = 10 * 60_000L;
    private static final long THROTTLE_WINDOW_MS = 5 * 60_000L;
    private static final int THROTTLE_WINDOW_HITS = 3;

    /** 接口级冷却：命中一次就停这个接口，其他接口照常，避免整轮任务被一个接口拖停 */
    private static final long THROTTLE_COOLDOWN_MS = 5 * 60_000L;
    private static final long THROTTLE_COOLDOWN_MAX_MS = 120 * 60_000L;
    private static final long BUSY_COOLDOWN_MS = 30 * 60_000L;
    private static final long UNSUPPORTED_COOLDOWN_MS = 12 * 3600_000L;
    /**
     * 请求里没有 source 时（无法按「接口 + 调用方」细分）的 400000040 冷却。
     * <p>日志里 AntOrchard 的切场景就是这种形态：以前 scope 为 null 时只做分类、不冷却，
     * 同一接口被反复重试（两分钟内二十多次），既浪费请求也在抬高风控概率。
     */
    private static final long UNSUPPORTED_UNSCOPED_COOLDOWN_MS = 2 * 3600_000L;
    /** 验证态连续命中逐级翻倍，封顶 4 小时（验证只能人工过，重试只会继续被拦） */
    private static final long VERIFY_COOLDOWN_MAX_MS = 4 * 3600_000L;
    /** error 48 / 当前网络不可用：只停该接口 1 分钟，不参与升级，避免真断网被当成风控 */
    private static final long NETWORK_COOLDOWN_MS = 60_000L;
    private static final int INTERFACE_MAP_LIMIT = 200;
    private static final int STREAK_LIMIT = 200;
    /** 验证限停期间每 5 分钟放行一次真实探测，成功即恢复任务，不必等人 */
    private static final long VERIFY_PROBE_INTERVAL_MS = 5 * 60_000L;
    /** 回放应答的最大长度；超长的列表类应答不缓存，改用同类最小应答 */
    private static final int BODY_MAX_LEN = 4096;
    /** 400000040 冷却键里的「接口与调用方」分隔符；只用于拼接，不参与接口名 */
    private static final String SCOPE_MARK = "#scope#";

    /**
     * 收取主链路：全局限停期间照样放行。
     * 一个会员/保险/运动接口被判风控，不应该把当天的森林收取整轮停掉。
     * 这些接口自己的 1009/验证冷却仍然生效（blockedResponse 先拦）。
     */
    private static final Set<String> CORE_INTERFACES = new HashSet<>(Arrays.asList(
            "alipay.antforest.forest.h5.queryHomePage",
            "alipay.antforest.forest.h5.queryFriendHomePage",
            "alipay.antforest.forest.h5.queryEnergyRanking",
            "alipay.antforest.forest.h5.fillUserRobFlag",
            "alipay.antmember.forest.h5.collectEnergy"));

    private static final long VERIFY_LOG_GAP_MS = 30 * 60_000L;
    private static final long THROTTLE_LOG_GAP_MS = 10 * 60_000L;
    private static final long BUSY_LOG_GAP_MS = 30 * 60_000L;
    private static final long UNSUPPORTED_LOG_GAP_MS = 12 * 3600_000L;
    private static final long NETWORK_LOG_GAP_MS = 10 * 60_000L;
    private static final long BLOCK_LOG_GAP_MS = 10 * 60_000L;

    /** key -> 上次打印时间；用于同类日志去重 */
    private static final Map<String, Long> LAST_LOG = new ConcurrentHashMap<>();
    /** 最近一次限流时间戳，用于识别「成串限流」 */
    private static final Deque<Long> THROTTLE_HITS = new ArrayDeque<>();

    private static volatile long suspendUntil;
    private static volatile Kind suspendKind = Kind.NONE;
    private static volatile boolean suspendLoaded;
    /** 接口名 -> 冷却截止时间；与全局限停分开持久化 */
    private static final Map<String, Long> INTERFACE_UNTIL = new ConcurrentHashMap<>();
    /** 接口名 -> 连续命中次数；失败一次加一，接口成功应答后清零 */
    private static final Map<String, Integer> INTERFACE_STREAK = new ConcurrentHashMap<>();
    /** 由验证态触发的冷却键；验证通过后只清这些，1009/102/400000040 的冷却保持不动 */
    private static final Set<String> VERIFY_KEYS = ConcurrentHashMap.newKeySet();
    /** 下一次允许探测的时间；只对验证限停生效 */
    private static volatile long verifyProbeAt;
    /** 冷却键 -> 触发冷却的那次应答；冷却期原样回放，调用方按原有失败分支处理，不抛异常 */
    private static final Map<String, String> INTERFACE_BODY = new ConcurrentHashMap<>();
    private static volatile boolean interfaceLoaded;

    private ServerGuard() {
    }

    /** 应答分类：只按错误码和固定文案，不看调用方上下文。 */
    public static Kind classify(JSONObject jo) {
        if (jo == null) {
            return Kind.NONE;
        }
        String code = jo.optString("code", "").trim();
        if (code.isEmpty()) {
            code = jo.optString("errorCode", "").trim();
        }
        if ("400000040".equals(code)) {
            return Kind.UNSUPPORTED;
        }
        // 成功应答里也可能出现「风险测评」「验证码」等字样，只有失败应答才参与风控分类
        boolean failed = !jo.optBoolean("success", false) && !jo.optBoolean("isSuccess", false)
                && !"SUCCESS".equals(jo.optString("memo")) && !"SUCCESS".equals(jo.optString("resultCode"));
        if (!failed) {
            return Kind.NONE;
        }
        String text = jo.toString();
        // 「不支持 rpc 调用」有两种形态：400000040（antiep 家族）和框架的
        // 3D26「不支持 rpc 调用，不可重试」（带空格）。后者同样不可重试，按 UNSUPPORTED 处理。
        if (text.contains("不支持 rpc 调用") || text.contains("不支持rpc调用") || text.contains("不支持RPC调用")) {
            return Kind.UNSUPPORTED;
        }
        if (text.contains("请进行验证") || text.contains("验证后继续") || text.contains("风险")
                || text.contains("访问被拒绝") || text.contains("封禁") || text.contains("被限制")) {
            return Kind.VERIFY;
        }
        String resultCode = jo.optString("resultCode", "").trim();
        if ("102".equals(resultCode) || text.contains("系统繁忙")
                || text.contains("服务器正在开小差") || text.contains("系统出错")) {
            return Kind.BUSY;
        }
        // 48「当前网络不可用」既可能是真断网，也可能是服务端断流；只做 1 分钟短冷却，不算风控
        if (jo.optInt("error", 0) == 48 || text.contains("当前网络不可用")) {
            return Kind.NETWORK;
        }
        if (jo.optInt("error", 0) == 1009 || "1009".equals(code) || "1009".equals(resultCode)
                || text.contains("人气太旺") || text.contains("请稍后再试")
                || text.contains("操作存在异常") || text.contains("近期操作异常")) {
            return Kind.THROTTLE;
        }
        return Kind.NONE;
    }

    public static Kind classify(String response) {
        if (response == null || response.isEmpty()) {
            return Kind.NONE;
        }
        try {
            return classify(new JSONObject(response));
        } catch (Throwable t) {
            return Kind.NONE;
        }
    }

    /** 应答是否属于「少打日志、不要内部重试」的类别。 */
    public static boolean isNoise(JSONObject jo) {
        return classify(jo) != Kind.NONE;
    }

    public static boolean isNoise(String response) {
        return classify(response) != Kind.NONE;
    }

    /**
     * 汇总一次应答：按类别延长限停窗口，并做日志去重。
     * <p>由 RPC 桥在拿到响应后调用，method 是真实接口名。
     */
    public static void onResponse(String method, JSONObject jo) {
        onResponse(method, null, jo);
    }

    /**
     * 带请求参数的重载：400000040 的冷却按「接口 + source + requestType」定位。
     * 同一接口换个调用方往往可用（finishTask 的 ANTFARM_ORCHARD 可用、antorchard 被拒），
     * 所以不能按方法名一刀切。
     */
    public static void onResponse(String method, String requestData, JSONObject jo) {
        Kind kind = classify(jo);
        if (kind == Kind.NONE) {
            if (isSuccess(jo)) {
                // 探测请求成功：验证已解除，立刻恢复任务，不用等人
                if (suspendKind == Kind.VERIFY) {
                    clearVerifySuspend();
                    Log.record("✅验证已解除（接口恢复正常），任务继续");
                    NotificationUtil.updateStatusText("验证已解除，任务继续");
                }
                // 接口恢复：清掉它的冷却与连击，下次再失败从基础时长重新算
                clearInterface(method);
            }
            return;
        }
        long now = System.currentTimeMillis();
        String name = method == null || method.isEmpty() ? "未知接口" : method;
        String body = jo == null ? null : jo.toString();
        switch (kind) {
            case VERIFY: {
                int level = incStreak(name);
                // 只停这一个接口，不动全局：收能量、好友主页等主链路继续跑
                long cool = escalate(VERIFY_INTERFACE_MS, level, VERIFY_COOLDOWN_MAX_MS);
                coolInterface(name, now + cool, body);
                VERIFY_KEYS.add(name);
                if (shouldLog("verify:" + name, VERIFY_LOG_GAP_MS)) {
                    String tip = "⛔风控验证：" + name + " 需要二次验证，该接口自动降频 "
                            + (cool / 60_000L) + " 分钟（连续第 " + level
                            + " 次），其他任务与收能量继续；验证弹窗自动处理，到期自动重试";
                    Log.record(tip);
                    Log.other(tip);
                }
                NotificationUtil.updateStatusText("风控验证：接口级降频，任务继续");
                break;
            }
            case THROTTLE: {
                int level = incStreak(name);
                long cool = escalate(THROTTLE_COOLDOWN_MS, level, THROTTLE_COOLDOWN_MAX_MS);
                coolInterface(name, now + cool, body);
                int hits;
                synchronized (THROTTLE_HITS) {
                    THROTTLE_HITS.addLast(now);
                    while (!THROTTLE_HITS.isEmpty() && now - THROTTLE_HITS.peekFirst() > THROTTLE_WINDOW_MS) {
                        THROTTLE_HITS.removeFirst();
                    }
                    hits = THROTTLE_HITS.size();
                }
                if (hits >= THROTTLE_WINDOW_HITS && suspend(now + THROTTLE_SUSPEND_MS, Kind.THROTTLE)) {
                    String tip = "⏳限流成串：" + THROTTLE_WINDOW_MS / 60_000 + " 分钟内 " + hits
                            + " 次（最近一次 " + name + "），已暂停全部任务至 "
                            + time(now + THROTTLE_SUSPEND_MS);
                    Log.record(tip);
                    Log.other(tip);
                }
                if (shouldLog("throttle:" + name, THROTTLE_LOG_GAP_MS)) {
                    Log.record("⏳服务端限流：" + name + "（接口冷却 " + (cool / 60_000L)
                            + " 分钟，连续第 " + level + " 次命中，期间不再请求）");
                }
                break;
            }
            case BUSY:
                coolInterface(name, now + BUSY_COOLDOWN_MS, body);
                if (shouldLog("busy:" + name, BUSY_LOG_GAP_MS)) {
                    Log.record("🌧️系统繁忙：" + name + "（接口冷却 " + BUSY_COOLDOWN_MS / 60_000
                            + " 分钟，期间不再请求）");
                }
                break;
            case UNSUPPORTED: {
                String scope = unsupportedScope(name, requestData);
                if (scope != null) {
                    coolInterface(scope, now + UNSUPPORTED_COOLDOWN_MS, body);
                } else {
                    // 没有 source 就无法细分调用方，退化成接口级 2 小时冷却；
                    // 不冷却的话同一接口会在同一轮里被反复重试，日志与请求量都会爆掉。
                    coolInterface(name, now + UNSUPPORTED_UNSCOPED_COOLDOWN_MS, body);
                }
                if (shouldLog("unsupported:" + name, UNSUPPORTED_LOG_GAP_MS)) {
                    Log.record("🚫不支持 rpc 调用：" + name
                            + (scope == null
                            ? "（调用方未标识，2 小时内不再请求）"
                            : "（" + scopeLabel(scope) + " 调用方，12 小时内不再请求）"));
                }
                break;
            }
            case NETWORK:
                coolInterface(name, now + NETWORK_COOLDOWN_MS, body);
                if (shouldLog("network:" + name, NETWORK_LOG_GAP_MS)) {
                    Log.record("📴网络不可用（error 48）：" + name + "（该接口停 1 分钟，不影响其它接口）");
                }
                break;
            default:
                break;
        }
    }

    public static void onResponse(String method, String response) {
        if (response == null || response.isEmpty()) {
            return;
        }
        try {
            onResponse(method, new JSONObject(response));
        } catch (Throwable ignored) {
        }
    }

    /** 字符串应答 + 请求参数的重载：桥里拿到的是 toJSONString()，这里负责转成 JSONObject 再分类。 */
    public static void onResponse(String method, String requestData, String response) {
        if (response == null || response.isEmpty()) {
            return;
        }
        try {
            onResponse(method, requestData, new JSONObject(response));
        } catch (Throwable ignored) {
        }
    }

    /**
     * RPC 入口检查：全局限停期间直接结束本轮（由 ModelTask 收尾），避免继续刷接口。
     */
    public static void requireAvailable(String method) {
        String name = method == null || method.isEmpty() ? "未知接口" : method;
        // 收取主链路不受任何全局限停影响
        if (CORE_INTERFACES.contains(name)) {
            return;
        }
        if (!isSuspended()) {
            return;
        }
        if (suspendKind == Kind.VERIFY && allowVerifyProbe()) {
            return;
        }
        // 限停的调用方本应是任务线程：任务线程不接这个异常最多死一条线程，
        // 而主线程一旦抛出会直接把宿主进程带走，用户看到的就是「支付宝闪退」。
        // 主线程只记录并放行，避免把限停变成崩溃。
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (shouldLogRisk("suspendMainThread")) {
                Log.record("⏸限停期间主线程发起 RPC，已放行以避免宿主崩溃：" + name);
            }
            return;
        }
        throw new TaskCancelledException(suspendTip() + "，跳过 " + name);
    }

    /**
     * 接口级冷却判断：命中过 1009/102/400000040/验证的接口，在冷却期内直接跳过，不发网络请求。
     * <p>只停这一个接口，其他接口照常跑，避免一个活动内专用接口把整轮任务拖停。
     */
    public static boolean isInterfaceBlocked(String method) {
        return isInterfaceBlocked(method, null);
    }

    public static boolean isInterfaceBlocked(String method, String requestData) {
        return blockedResponse(method, requestData) != null;
    }

    /**
     * 冷却期内的回放应答：不发网络请求，但返回触发冷却的那次错误应答。
     * <p>桥返回 null 会让调用方的 {@code new JSONObject(...)} 抛 JSONException，
     * 而 1009/102/400000040/验证这四类应答是调用方本来就处理过的，原样回放最安全。
     *
     * @return 冷却中返回应答字符串；未冷却返回 null
     */
    public static String blockedResponse(String method, String requestData) {
        // 验证限停期间能被放行的只有探测请求，不能被接口冷却回放挡回去
        if (suspendKind == Kind.VERIFY && System.currentTimeMillis() < suspendUntil) {
            return null;
        }
        String name = normalize(method);
        loadPersistedInterfaces();
        long now = System.currentTimeMillis();
        String key = activeKey(name, requestData, now);
        if (key == null) {
            return null;
        }
        Long until = INTERFACE_UNTIL.get(key);
        if (shouldLog("block:" + key, BLOCK_LOG_GAP_MS)) {
            Log.record("⏸接口冷却：" + pretty(key) + "（还剩 "
                    + ((until - now) / 60_000L + 1) + " 分钟，本次不发请求）");
        }
        String body = INTERFACE_BODY.get(key);
        return body == null || body.isEmpty() ? defaultBody(until - now) : body;
    }

    private static String activeKey(String name, String requestData, long now) {
        Long until = INTERFACE_UNTIL.get(name);
        if (until != null && until > now) {
            return name;
        }
        String scope = unsupportedScope(name, requestData);
        if (scope != null) {
            until = INTERFACE_UNTIL.get(scope);
            if (until != null && until > now) {
                return scope;
            }
        }
        return null;
    }

    /** 没缓存到原应答时的同类最小应答，保证调用方仍走既有的失败分支。 */
    private static String defaultBody(long remainMs) {
        if (remainMs <= 2 * 60_000L) {
            return "{\"success\":false,\"error\":48,\"errorMessage\":\"当前网络不可用，请稍后重试\"}";
        }
        if (remainMs > 6 * 3600_000L) {
            return "{\"success\":false,\"code\":\"400000040\",\"desc\":\"不支持rpc调用\"}";
        }
        if (remainMs > 20 * 60_000L) {
            return "{\"success\":false,\"resultCode\":\"102\",\"memo\":\"系统繁忙，请稍后再试\"}";
        }
        return "{\"success\":false,\"error\":1009,\"errorMessage\":\"人气太旺啦，请稍后再试\"}";
    }

    /** 把回放应答解析成对象；解析失败返回 null，不影响回放字符串本身。 */
    public static Object parseBody(String body) {
        try {
            return new JSONObject(body);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 400000040 冷却键：method#scope#source|requestType；参数里没有 source 时返回 null（只记日志，不冷却）。 */
    private static String unsupportedScope(String method, String requestData) {
        if (requestData == null || requestData.isEmpty()) {
            return null;
        }
        try {
            JSONObject first = new JSONArray(requestData).optJSONObject(0);
            if (first == null) {
                return null;
            }
            String source = first.optString("source", "").trim();
            if (source.isEmpty()) {
                return null;
            }
            return method + SCOPE_MARK + source + "|" + first.optString("requestType", "").trim();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String scopeLabel(String scope) {
        int i = scope.indexOf(SCOPE_MARK);
        return i < 0 ? scope : scope.substring(i + SCOPE_MARK.length());
    }

    private static String pretty(String key) {
        return key.replace(SCOPE_MARK, " / ");
    }

    /** 设置接口冷却；只延长、不缩短。 */
    private static void coolInterface(String method, long until, String body) {
        String name = normalize(method);
        synchronized (ServerGuard.class) {
            Long prev = INTERFACE_UNTIL.get(name);
            if (prev != null && prev >= until) {
                return;
            }
            INTERFACE_UNTIL.put(name, until);
            INTERFACE_BODY.put(name, body == null || body.length() > BODY_MAX_LEN
                    ? defaultBody(until - System.currentTimeMillis()) : body);
            pruneInterfaces();
            persistInterfaces();
        }
    }

    /** 应答是否成功：三套字段任一声明成功即可。 */
    private static boolean isSuccess(JSONObject jo) {
        if (jo == null) {
            return false;
        }
        return jo.optBoolean("success", false) || jo.optBoolean("isSuccess", false)
                || "SUCCESS".equals(jo.optString("memo")) || "SUCCESS".equals(jo.optString("resultCode"));
    }

    /** 连续命中次数：失败一次加一，用于把冷却时长逐级翻倍；接口成功应答后清零。 */
    private static int incStreak(String key) {
        String name = normalize(key);
        synchronized (ServerGuard.class) {
            Integer prev = INTERFACE_STREAK.get(name);
            int level = prev == null ? 1 : prev + 1;
            INTERFACE_STREAK.put(name, level);
            if (INTERFACE_STREAK.size() > STREAK_LIMIT) {
                pruneStreak();
            }
            persistInterfaces();
            return level;
        }
    }

    /** base 翻倍 level-1 次，封顶 max。 */
    private static long escalate(long base, int level, long max) {
        long value = base;
        for (int i = 1; i < level && value < max; i++) {
            value = value * 2;
        }
        return Math.min(value, max);
    }

    /** 网络恢复后解除该接口的短冷却，确保紧接着的重试真正发到宿主，而不是回放 error 48。 */
    public static void clearNetworkCooldown(String method) {
        loadPersistedInterfaces();
        String name = normalize(method);
        synchronized (ServerGuard.class) {
            if (classify(INTERFACE_BODY.get(name)) != Kind.NETWORK) {
                return;
            }
            boolean changed = INTERFACE_UNTIL.remove(name) != null;
            changed = INTERFACE_BODY.remove(name) != null || changed;
            changed = INTERFACE_STREAK.remove(name) != null || changed;
            if (changed) {
                persistInterfaces();
            }
        }
    }

    /** 接口恢复：清掉冷却、缓存应答与连击计数。 */
    private static void clearInterface(String method) {
        String name = normalize(method);
        synchronized (ServerGuard.class) {
            boolean changed = INTERFACE_UNTIL.remove(name) != null;
            changed = INTERFACE_BODY.remove(name) != null || changed;
            changed = INTERFACE_STREAK.remove(name) != null || changed;
            for (Iterator<Map.Entry<String, Long>> it = INTERFACE_UNTIL.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Long> entry = it.next();
                if (entry.getKey().startsWith(name + SCOPE_MARK)) {
                    INTERFACE_BODY.remove(entry.getKey());
                    INTERFACE_STREAK.remove(entry.getKey());
                    it.remove();
                    changed = true;
                }
            }
            if (changed) {
                persistInterfaces();
            }
        }
    }

    private static void pruneStreak() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Integer>> it = INTERFACE_STREAK.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Integer> entry = it.next();
            Long until = INTERFACE_UNTIL.get(entry.getKey());
            if (until == null || until <= now) {
                it.remove();
            }
        }
    }

    private static void pruneInterfaces() {
        if (INTERFACE_UNTIL.size() <= INTERFACE_MAP_LIMIT) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Long>> it = INTERFACE_UNTIL.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> entry = it.next();
            if (entry.getValue() <= now) {
                INTERFACE_BODY.remove(entry.getKey());
                it.remove();
            }
        }
    }

    private static void loadPersistedInterfaces() {
        if (interfaceLoaded) {
            return;
        }
        synchronized (ServerGuard.class) {
            if (interfaceLoaded) {
                return;
            }
            interfaceLoaded = true;
            try {
                String raw = RuntimeInfo.getInstance().getString(KEY_INTERFACES);
                if (raw == null || raw.isEmpty()) {
                    return;
                }
                JSONObject jo = new JSONObject(raw);
                long now = System.currentTimeMillis();
                Iterator<String> it = jo.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    long until = jo.optLong(key, 0L);
                    if (until > now) {
                        INTERFACE_UNTIL.put(key, until);
                    }
                }
                String rawBodies = RuntimeInfo.getInstance().getString(KEY_BODIES);
                if (rawBodies != null && !rawBodies.isEmpty()) {
                    JSONObject bodies = new JSONObject(rawBodies);
                    Iterator<String> bit = bodies.keys();
                    while (bit.hasNext()) {
                        String key = bit.next();
                        if (INTERFACE_UNTIL.containsKey(key)) {
                            String body = bodies.optString(key, "");
                            if (!body.isEmpty()) {
                                INTERFACE_BODY.put(key, body);
                            }
                        }
                    }
                }
                String rawStreak = RuntimeInfo.getInstance().getString(KEY_STREAK);
                if (rawStreak != null && !rawStreak.isEmpty()) {
                    JSONObject streak = new JSONObject(rawStreak);
                    Iterator<String> sit = streak.keys();
                    while (sit.hasNext()) {
                        String key = sit.next();
                        int level = streak.optInt(key, 0);
                        if (level > 0) {
                            INTERFACE_STREAK.put(key, level);
                        }
                    }
                }
            } catch (Throwable t) {
                Log.i(TAG, "读取接口冷却失败: " + t);
            }
        }
    }

    private static void persistInterfaces() {
        try {
            long now = System.currentTimeMillis();
            JSONObject jo = new JSONObject();
            JSONObject bodies = new JSONObject();
            for (Map.Entry<String, Long> entry : INTERFACE_UNTIL.entrySet()) {
                if (entry.getValue() != null && entry.getValue() > now) {
                    jo.put(entry.getKey(), entry.getValue());
                    String body = INTERFACE_BODY.get(entry.getKey());
                    if (body != null && !body.isEmpty()) {
                        bodies.put(entry.getKey(), body);
                    }
                }
            }
            RuntimeInfo.getInstance().put(KEY_INTERFACES, jo.toString());
            RuntimeInfo.getInstance().put(KEY_BODIES, bodies.toString());
            JSONObject streak = new JSONObject();
            for (Map.Entry<String, Integer> entry : INTERFACE_STREAK.entrySet()) {
                if (entry.getValue() != null && entry.getValue() > 0) {
                    streak.put(entry.getKey(), entry.getValue());
                }
            }
            RuntimeInfo.getInstance().put(KEY_STREAK, streak.toString());
        } catch (Throwable t) {
            Log.i(TAG, "写入接口冷却失败: " + t);
        }
    }

    private static String normalize(String method) {
        return method == null || method.isEmpty() ? "未知接口" : method;
    }

    public static boolean isSuspended() {
        loadPersisted();
        return System.currentTimeMillis() < suspendUntil;
    }

    /**
     * 验证通过：清掉验证类冷却与全局限停，让任务立刻恢复。
     * <p>自动过滑块（拼图/字段直提）成功后由验证钩子调用；只清验证造成的冷却，
     * 1009 限流、102 繁忙、400000040 的冷却继续保留，避免验证一过就立刻回撞。
     */
    public static void onVerifySolved() {
        loadPersistedInterfaces();
        boolean changed = false;
        synchronized (THROTTLE_HITS) {
            THROTTLE_HITS.clear();
        }
        synchronized (ServerGuard.class) {
            for (String key : VERIFY_KEYS.toArray(new String[0])) {
                changed = INTERFACE_UNTIL.remove(key) != null || changed;
                INTERFACE_BODY.remove(key);
                INTERFACE_STREAK.remove(key);
            }
            VERIFY_KEYS.clear();
            verifyProbeAt = 0L;
        }
        clearVerifySuspend();
        if (changed) {
            persistInterfaces();
        }
        Log.record("✅验证已通过：解除验证冷却，任务继续");
        NotificationUtil.updateStatusText("验证已通过，任务继续");
    }

    /** 只解除验证限停，不动接口冷却与连击；验证通过或探测成功时调用。 */
    private static void clearVerifySuspend() {
        synchronized (ServerGuard.class) {
            if (suspendKind != Kind.VERIFY) {
                return;
            }
            suspendUntil = 0L;
            suspendKind = Kind.NONE;
            verifyProbeAt = 0L;
            persist(0L, Kind.NONE);
        }
    }

    /** 验证限停期间每 5 分钟放行一次探测；放行的请求会绕过接口冷却。 */
    private static boolean allowVerifyProbe() {
        long now = System.currentTimeMillis();
        synchronized (ServerGuard.class) {
            if (now < verifyProbeAt) {
                return false;
            }
            verifyProbeAt = now + VERIFY_PROBE_INTERVAL_MS;
            Log.record("🔎验证限停中：放行一次探测请求，成功即恢复任务");
            return true;
        }
    }

    public static Kind suspendKind() {
        loadPersisted();
        return suspendKind;
    }

    public static String suspendTip() {
        loadPersisted();
        long now = System.currentTimeMillis();
        if (now >= suspendUntil) {
            // 未限停时不能说「已暂停至 08:00」：这里只表示本次请求不再重试
            return "本次请求未重试";
        }
        long left = suspendUntil - now;
        String what = suspendKind == Kind.VERIFY ? "服务端要求验证" : "服务端限流";
        return what + "，已暂停至 " + time(suspendUntil) + "（剩 " + (left / 60_000L + 1) + " 分钟）";
    }

    /** 风控提示去重：同一模块 30 分钟内只提示一次。 */
    public static boolean shouldLogRisk(String module) {
        return shouldLog("risk:" + (module == null ? "" : module), VERIFY_LOG_GAP_MS);
    }

    /** 账号级「访问被拒绝」的默认限停时长：这类拦截只能等风控冷却或换干净网络，继续请求只会加重风险 */
    private static final long ACCOUNT_RESTRICT_SUSPEND_MS = 30 * 60_000L;

    /**
     * 账号级拒绝访问：「访问被拒绝」「设备可能存在风险」。
     * <p>与滑块/拼图验证不同，这类提示是服务端直接拒绝，手动验证与自动验证都没有可通过的路径；
     * 原先只靠接口级冷却，任务还会继续请求两分钟以上，这里改为全局限停一段时间。
     * <p>按 {@link Kind#VERIFY} 记录：每 5 分钟放行一次探测，接口恢复后自动解除；
     * 进程重启会清掉该状态，下次再遇到会重新判停。
     */
    public static void suspendForAccountRestriction(String tip) {
        long until = System.currentTimeMillis() + ACCOUNT_RESTRICT_SUSPEND_MS;
        if (!suspend(until, Kind.VERIFY)) {
            // 已有更长的限停（或本次判定不更晚）就不重复提示
            return;
        }
        if (shouldLogRisk("accountRestrict")) {
            String text = "⛔账号级限制：支付宝提示[" + (tip == null || tip.isEmpty() ? "访问被拒绝" : tip)
                    + "]，已暂停全部任务至 " + time(until)
                    + "；请关闭代理/VPN 或切换网络后重试";
            Log.record(text);
            Log.other(text);
        }
        NotificationUtil.updateStatusText("支付宝拒绝访问，任务暂停至 " + time(until));
    }

    /** 设置限停窗口；只延长、不缩短。返回是否真的延长了。 */
    private static boolean suspend(long until, Kind kind) {
        synchronized (ServerGuard.class) {
            if (until <= suspendUntil) {
                return false;
            }
            suspendUntil = until;
            suspendKind = kind;
            persist(until, kind);
            return true;
        }
    }

    private static void loadPersisted() {
        if (suspendLoaded) {
            return;
        }
        synchronized (ServerGuard.class) {
            if (suspendLoaded) {
                return;
            }
            suspendLoaded = true;
            try {
                RuntimeInfo info = RuntimeInfo.getInstance();
                long until = info.getLong(KEY_UNTIL, 0L);
                Kind persisted = parseKind(info.getString(KEY_KIND));
                // 旧版本把验证写成全局限停；现在验证只做接口级冷却，读到就丢弃，避免升级后继续停全局
                if (until > System.currentTimeMillis() && persisted != Kind.VERIFY) {
                    suspendUntil = until;
                    suspendKind = persisted;
                }
            } catch (Throwable t) {
                Log.i(TAG, "读取限停状态失败: " + t);
            }
        }
    }

    private static void persist(long until, Kind kind) {
        try {
            RuntimeInfo info = RuntimeInfo.getInstance();
            info.put(KEY_UNTIL, until);
            info.put(KEY_KIND, kind.name());
            info.save();
        } catch (Throwable t) {
            Log.i(TAG, "写入限停状态失败: " + t);
        }
    }

    private static Kind parseKind(String name) {
        if (name == null || name.isEmpty()) {
            return Kind.THROTTLE;
        }
        try {
            return Kind.valueOf(name);
        } catch (Throwable t) {
            return Kind.THROTTLE;
        }
    }

    private static long logGap(Kind kind) {
        switch (kind) {
            case VERIFY:
                return VERIFY_LOG_GAP_MS;
            case THROTTLE:
                return THROTTLE_LOG_GAP_MS;
            case BUSY:
                return BUSY_LOG_GAP_MS;
            case UNSUPPORTED:
                return UNSUPPORTED_LOG_GAP_MS;
            case NETWORK:
                return NETWORK_LOG_GAP_MS;
            default:
                return 60_000L;
        }
    }

    private static boolean shouldLog(String key, long gapMs) {
        long now = System.currentTimeMillis();
        synchronized (LAST_LOG) {
            Long last = LAST_LOG.get(key);
            if (last != null && now - last < gapMs) {
                return false;
            }
            LAST_LOG.put(key, now);
            return true;
        }
    }

    private static String time(long at) {
        try {
            return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(at));
        } catch (Throwable t) {
            return "";
        }
    }
}

