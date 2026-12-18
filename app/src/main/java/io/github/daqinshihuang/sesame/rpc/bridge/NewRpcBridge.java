package io.github.daqinshihuang.sesame.rpc.bridge;

import io.github.daqinshihuang.sesame.util.XHelpers;
import io.github.daqinshihuang.sesame.entity.RpcEntity;
import io.github.daqinshihuang.sesame.hook.ApplicationHook;
import io.github.daqinshihuang.sesame.model.normal.base.BaseModel;
import io.github.daqinshihuang.sesame.rpc.RpcStats;
import io.github.daqinshihuang.sesame.rpc.intervallimit.RpcIntervalLimit;
import io.github.daqinshihuang.sesame.util.ClassUtil;
import io.github.daqinshihuang.sesame.util.Log;
import io.github.daqinshihuang.sesame.util.MessageUtil;
import io.github.daqinshihuang.sesame.util.NotificationUtil;
import io.github.daqinshihuang.sesame.util.RandomUtil;
import io.github.daqinshihuang.sesame.util.RunGeneration;
import io.github.daqinshihuang.sesame.util.ServerGuard;
import io.github.daqinshihuang.sesame.util.TaskCancelledException;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.TimeoutException;

/** 新版 RPC 接口与抓包记录，最低支持支付宝 v10.3.96.8100 */
public class NewRpcBridge implements RpcBridge {

    private static final String TAG = NewRpcBridge.class.getSimpleName();

    private ClassLoader loader;

    private Object newRpcInstance;

    private Method parseObjectMethod;

    private Class<?>[] bridgeCallbackClazzArray;

    private Method newRpcCallMethod;

    @Override
    public RpcVersion getVersion() {
        return RpcVersion.NEW;
    }

    @Override
    public void load() throws Exception {
        loader = ApplicationHook.getClassLoader();
        try {
            Object service = XHelpers.callStaticMethod(XHelpers.findClass("com.alipay.mobile.nebulacore.Nebula", loader), "getService");
            Object extensionManager = XHelpers.callMethod(service, "getExtensionManager");
            Method getExtensionByName = extensionManager.getClass().getDeclaredMethod("createExtensionInstance", Class.class);
            getExtensionByName.setAccessible(true);
            newRpcInstance = getExtensionByName.invoke(null, loader.loadClass("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension"));
            if (newRpcInstance == null) {
                Object nodeExtensionMap = XHelpers.callMethod(extensionManager, "getNodeExtensionMap");
                if (nodeExtensionMap != null) {
                    @SuppressWarnings("unchecked")
                    Map<Object, Map<String, Object>> map = (Map<Object, Map<String, Object>>) nodeExtensionMap;
                    for (Map.Entry<Object, Map<String, Object>> entry : map.entrySet()) {
                        Map<String, Object> map1 = entry.getValue();
                        for (Map.Entry<String, Object> entry1 : map1.entrySet()) {
                            if ("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension".equals(entry1.getKey())) {
                                newRpcInstance = entry1.getValue();
                                break;
                            }
                        }
                    }
                }
                if (newRpcInstance == null) {
                    Log.i(TAG, "get newRpcInstance null");
                    throw new RuntimeException("get newRpcInstance is null");
                }
            }
            parseObjectMethod = loader.loadClass("com.alibaba.fastjson.JSON").getMethod("parseObject", String.class);
            Class<?> bridgeCallbackClazz = loader.loadClass("com.alibaba.ariver.engine.api.bridge.extension.BridgeCallback");
            bridgeCallbackClazzArray = new Class[]{bridgeCallbackClazz};
            newRpcCallMethod = newRpcInstance.getClass().getMethod("rpc"
                    , String.class
                    , boolean.class
                    , boolean.class
                    , String.class
                    , loader.loadClass(ClassUtil.JSON_OBJECT_NAME)
                    , String.class
                    , loader.loadClass(ClassUtil.JSON_OBJECT_NAME)
                    , boolean.class
                    , boolean.class
                    , int.class
                    , boolean.class
                    , String.class
                    , loader.loadClass("com.alibaba.ariver.app.api.App")
                    , loader.loadClass("com.alibaba.ariver.app.api.Page")
                    , loader.loadClass("com.alibaba.ariver.engine.api.bridge.model.ApiContext")
                    , bridgeCallbackClazz
            );
        } catch (Exception e) {
            Log.i(TAG, "get newRpcCallMethod err:");
            throw e;
        }
    }

    @Override
    public void unload() {
        newRpcCallMethod = null;
        bridgeCallbackClazzArray = null;
        parseObjectMethod = null;
        newRpcInstance = null;
        loader = null;
    }

    /**
     * 代理回调的 Object 方法：宿主的 RPC 拦截链会把回调代理放进 ConcurrentHashMap，
     * 从而调用 hashCode()（此时 args 为 null）。原实现直接读 args.length 抛 NPE，
     * 整次 RPC 失败并被重试，是「系统繁忙/不支持 rpc/人气太旺」成串出现的直接原因之一。
     */
    private static Object proxyObjectMethod(Object proxy, Method method, Object[] args) {
        String name = method.getName();
        if ("hashCode".equals(name)) {
            return System.identityHashCode(proxy);
        }
        if ("equals".equals(name)) {
            return proxy == (args == null || args.length == 0 ? null : args[0]);
        }
        if ("toString".equals(name)) {
            return "SesameRpcCallback@" + Integer.toHexString(System.identityHashCode(proxy));
        }
        return null;
    }

    public String requestString(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        RpcEntity resRpcEntity = requestObject(rpcEntity, tryCount, retryInterval);
        if (resRpcEntity != null) {
            return resRpcEntity.getResponseString();
        }
        return null;
    }

    /**
     * 把调用方拼好的信封 JSON 原样发给 RpcBridgeExtension.rpc，不做任何字段加工。
     * 用来逐字节复现抓包里的真实请求（例如手点的 platformTaskSignUp 信封只有 4 个字段）。
     */
    @Override
    public String requestRawEnvelope(String method, String envelopeJson) {
        ServerGuard.requireAvailable(method);
        String replay = ServerGuard.blockedResponse(method, envelopeJson);
        if (replay != null) {
            return replay;
        }
        if (ApplicationHook.isOffline()) {
            Log.record("⏸离线态跳过RPC(raw)#method=" + method);
            return null;
        }
        final String[] result = new String[1];
        try {
            RpcIntervalLimit.enterIntervalLimit(method);
            RpcCallTimeout.invoke(newRpcCallMethod, newRpcInstance, method, false, false, "json",
                    parseObjectMethod.invoke(null, envelopeJson),
                    "", null, true, false, 0, false, "", null, null, null,
                    Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method innerMethod, Object[] args) {
                            if (innerMethod.getDeclaringClass() == Object.class) {
                                return proxyObjectMethod(proxy, innerMethod, args);
                            }
                            if (args != null && args.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                try {
                                    result[0] = (String) XHelpers.callMethod(args[0], "toJSONString");
                                } catch (Throwable ignored) {
                                }
                            }
                            return null;
                        }
                    })
            );
        } catch (TimeoutException e) {
            Log.record("RPC 请求超时（30秒），跳过本次：" + method);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable t) {
            Log.error("raw envelope | method: " + method + " err:");
            Log.printStackTrace(t);
        }
        return result[0];
    }

    @Override
    public RpcEntity requestObject(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        long rpcStart = System.currentTimeMillis();
        try {
            return doRequestObject(rpcEntity, tryCount, retryInterval);
        } finally {
            RpcStats.onRpc(System.currentTimeMillis() - rpcStart);
        }
    }

    private RpcEntity doRequestObject(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        // 本代已作废就不再发请求，避免旧代继续消耗资产
        if (RunGeneration.isStale()) {
            throw new TaskCancelledException();
        }
        String method = rpcEntity.getRequestMethod();
        // 服务端限流/验证冷却期内直接结束本轮，不再发请求
        ServerGuard.requireAvailable(method);
        // 该接口已命中限流/繁忙/活动内专用：冷却期内跳过，不发请求
        String replay = ServerGuard.blockedResponse(method, rpcEntity.getRequestData());
        if (replay != null) {
            rpcEntity.setResponseObject(ServerGuard.parseBody(replay), replay);
            return rpcEntity;
        }
        if (ApplicationHook.isOffline()) {
            // 离线态短路：返回 null 会让调用方 new JSONObject(null) 抛 NPE 并静默退出，
            // 现象是「模块秒完成但什么都没做」。必须留日志，否则无法区分「真没任务」和「全被短路」。
            Log.record("⏸离线态跳过RPC#method=" + method);
            return null;
        }
        int id = rpcEntity.hashCode();
        String data = rpcEntity.getRequestData();
        String relation = rpcEntity.getRequestRelation();
        try {
            int count = 0;
            do {
                count++;
                try {
                    RpcIntervalLimit.enterIntervalLimit(method);
                    RpcCallTimeout.invoke(newRpcCallMethod,
                            newRpcInstance, method, false, false, "json", parseObjectMethod.invoke(null, "{\"__apiCallStartTime\":" + System.currentTimeMillis() + ",\"apiCallLink\":\"XRiverNotFound\",\"execEngine\":\"XRiver\",\"operationType\":\"" + method + "\",\"requestData\":" + data + (relation == null ? "" : ",\"relationLocal\":" + relation) + "}"), "", null, true, false, 0, false, "", null, null, null, Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                                @Override
                                public Object invoke(Object proxy, Method innerMethod, Object[] args) {
                                    if (innerMethod.getDeclaringClass() == Object.class) {
                                        return proxyObjectMethod(proxy, innerMethod, args);
                                    }
                                    if (args.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                        try {
                                            Object obj = args[0];
                                            rpcEntity.setResponseObject(obj, (String) XHelpers.callMethod(obj, "toJSONString"));
                                            ServerGuard.onResponse(method, data, rpcEntity.getResponseString());
                                            if (!ServerGuard.isNoise(rpcEntity.getResponseString())
                                                    && !(Boolean) XHelpers.callMethod(obj, "containsKey", "success")
                                                    && !(Boolean) XHelpers.callMethod(obj, "containsKey", "isSuccess")) {
                                                rpcEntity.setError();
                                                MessageUtil.logRpcResponseWithoutSuccess("new rpc response",
                                                        rpcEntity.hashCode(), rpcEntity.getRequestMethod(),
                                                        rpcEntity.getRequestData(), rpcEntity.getResponseString());
                                            }
                                        } catch (Exception e) {
                                            rpcEntity.setError();
                                            Log.error("new rpc response | id: " + id + " | method: " + method + " err:");
                                            Log.printStackTrace(e);
                                        }
                                    }
                                    return null;
                                }
                            })
                    );
                    if (!rpcEntity.getHasResult()) {
                        // 30 秒超时仍无回调：打日志便于定位卡住模块的接口，不再静默
                        Log.record("RPC 无响应#method=" + method + "#attempt=" + count + "/" + tryCount);
                        return null;
                    }
                    if (!rpcEntity.getHasError()) {
                        return rpcEntity;
                    }
                    try {
                        String errorCode = (String) XHelpers.callMethod(rpcEntity.getResponseObject(), "getString", "error");
                        if ("2000".equals(errorCode)) {
                            if (!ApplicationHook.isOffline()) {
                                ApplicationHook.setOffline(true);
                                NotificationUtil.updateStatusText("登录超时");
                                if (BaseModel.getTimeoutRestart().getValue()) {
                                    Log.record("尝试重新登录");
                                    ApplicationHook.reLogin();
                                }
                            }
                            return null;
                        }
                        // 网络不可用（error 13/46/48 等，errorNo=3）：宿主链路未通，重试也是同样结果，
                        // 且上层会走网络恢复流程。快速失败返回，不让一次 RPC 卡住任务线程数分钟。
                        if ("3".equals((String) XHelpers.callMethod(rpcEntity.getResponseObject(), "optString", "errorNo", ""))) {
                            Log.record("RPC 网络不可用，快速失败#method=" + method + "#error=" + errorCode);
                            return rpcEntity;
                        }
                        return rpcEntity;
                    } catch (Exception e) {
                        Log.error("new rpc response | id: " + id + " | method: " + method + " get err:");
                        Log.printStackTrace(e);
                    }
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (TimeoutException e) {
                    Log.record("RPC 请求超时（30秒），跳过本次：" + method);
                    return null;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (Throwable t) {
                    Log.error("new rpc request | id: " + id + " | method: " + method + " err:");
                    Log.printStackTrace(t);
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            } while (count < tryCount);
            return null;
        } finally {
            Log.debug("New RPC\n方法: " + method + "\n参数: " + data + "\n数据: " + rpcEntity.getResponseString() + "\n");
        }
    }

    public RpcEntity newAsyncRequest(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        String method = rpcEntity.getRequestMethod();
        ServerGuard.requireAvailable(method);
        String replay = ServerGuard.blockedResponse(method, rpcEntity.getRequestData());
        if (replay != null) {
            rpcEntity.setResponseObject(ServerGuard.parseBody(replay), replay);
            return rpcEntity;
        }
        if (ApplicationHook.isOffline()) {
            return null;
        }
        int id = rpcEntity.hashCode();
        String args = rpcEntity.getRequestData();
        try {
            int count = 0;
            do {
                count++;
                try {
                    RpcCallTimeout.invoke(newRpcCallMethod,
                                newRpcInstance, method, false, false, "json", parseObjectMethod.invoke(null, "{\"__apiCallStartTime\":" + System.currentTimeMillis() + ",\"apiCallLink\":\"XRiverNotFound\",\"execEngine\":\"XRiver\",\"operationType\":\"" + method + "\",\"requestData\":" + args + "}"), "", null, true, false, 0, false, "", null, null, null, Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                                    @Override
                                    public Object invoke(Object proxy, Method innerMethod, Object[] innerArgs) {
                                        if (innerMethod.getDeclaringClass() == Object.class) {
                                            return proxyObjectMethod(proxy, innerMethod, innerArgs);
                                        }
                                        if (innerArgs.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                            try {
                                                synchronized (rpcEntity) {
                                                    Object obj = innerArgs[0];
                                                    String result = (String) XHelpers.callMethod(obj, "toJSONString");
                                                    rpcEntity.setResponseObject(obj, result);
                                                    ServerGuard.onResponse(method, args, result);
                                                    if (!ServerGuard.isNoise(result)
                                                            && !(Boolean) XHelpers.callMethod(obj, "containsKey", "success")
                                                            && !(Boolean) XHelpers.callMethod(obj, "containsKey", "isSuccess")) {
                                                        rpcEntity.setError();
                                                        MessageUtil.logRpcResponseWithoutSuccess("new rpc response",
                                                                rpcEntity.hashCode(), rpcEntity.getRequestMethod(),
                                                                rpcEntity.getRequestData(), rpcEntity.getResponseString());
                                                    }
                                                    Thread thread = rpcEntity.getRequestThread();
                                                    if (thread != null) {
                                                        rpcEntity.notifyAll();
                                                    }
                                                }
                                            } catch (Exception e) {
                                                rpcEntity.setError();
                                                Log.error("new rpc response | id: " + id + " | method: " + method + " err:");
                                                Log.printStackTrace(e);
                                                synchronized (rpcEntity) {
                                                    Thread thread = rpcEntity.getRequestThread();
                                                    if (thread != null) {
                                                        rpcEntity.notifyAll();
                                                    }
                                                }
                                            }
                                        }
                                        return null;
                                    }
                                })
                    );
                    synchronized (rpcEntity) {
                        if (!rpcEntity.getHasResult()) {
                            rpcEntity.wait(30_000);
                        }
                    }
                    if (!rpcEntity.getHasResult()) {
                        // 30 秒超时仍无回调：打日志便于定位卡住模块的接口，不再静默
                        Log.record("RPC 无响应#method=" + method + "#attempt=" + count + "/" + tryCount);
                        return null;
                    }
                    if (!rpcEntity.getHasError()) {
                        return rpcEntity;
                    }
                    try {
                        String errorCode = (String) XHelpers.callMethod(rpcEntity.getResponseObject(), "getString", "error");
                        if ("2000".equals(errorCode)) {
                            if (!ApplicationHook.isOffline()) {
                                ApplicationHook.setOffline(true);
                                NotificationUtil.updateStatusText("登录超时");
                                if (BaseModel.getTimeoutRestart().getValue()) {
                                    Log.record("尝试重新登录");
                                    ApplicationHook.reLogin();
                                }
                            }
                            return null;
                        }
                        // 网络不可用（error 13/46/48 等，errorNo=3）：宿主链路未通，重试也是同样结果，
                        // 且上层会走网络恢复流程。快速失败返回，不让一次 RPC 卡住任务线程数分钟。
                        if ("3".equals((String) XHelpers.callMethod(rpcEntity.getResponseObject(), "optString", "errorNo", ""))) {
                            Log.record("RPC 网络不可用，快速失败#method=" + method + "#error=" + errorCode);
                            return rpcEntity;
                        }
                        return rpcEntity;
                    } catch (Exception e) {
                        Log.error("new rpc response | id: " + id + " | method: " + method + " get err:");
                        Log.printStackTrace(e);
                    }
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (TimeoutException e) {
                    Log.record("RPC 请求超时（30秒），跳过本次：" + method);
                    return null;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (Throwable t) {
                    Log.error("new rpc request | id: " + id + " | method: " + method + " err:");
                    Log.printStackTrace(t);
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            } while (count < tryCount);
            return null;
        } finally {
            Log.debug("New RPC\n方法: " + method + "\n参数: " + args + "\n数据: " + rpcEntity.getResponseString() + "\n");
        }
    }

}
