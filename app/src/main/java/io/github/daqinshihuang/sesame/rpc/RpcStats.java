package io.github.daqinshihuang.sesame.rpc;

import io.github.daqinshihuang.sesame.data.task.ModelTask;

/**
 * 每模块 RPC 耗时埋点（只读测量，不改变任何请求行为）。
 *
 * <p>用法：{@code ModelTask} 在模块 run() 前 {@link #begin(String)}、收尾 {@link #end(Session)}；
 * 两个 RPC 桥（New/Old）在 requestObject 外层计时后调 {@link #onRpc(long)}。
 *
 * <p>归属：按线程归属当前模块会话，仅统计任务主线程发起的 RPC；
 * 子线程/无线程上下文的请求不计入（森林、庄园等主流程均在主线程串行发起，已够定位慢模块）。
 * 支持 isSync 同线程嵌套起跑：begin 记住外层会话，end 恢复，内层结束不会吃掉外层计数。
 *
 * <p>计数始终进行（两次取毫秒 + 两次自增，开销可忽略），是否输出由调用方按调试日志开关决定。
 */
public final class RpcStats {

    private RpcStats() {
    }

    /** 一次模块执行内的 RPC 累计。count/costMs 仅供本线程读写，无需加锁。 */
    public static final class Session {
        public final String module;
        public int count;
        public long costMs;
        final Session parent;

        Session(String module, Session parent) {
            this.module = module;
            this.parent = parent;
        }
    }

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();

    /** 开启本模块会话并设为当前线程归属；返回会话供收尾读取与恢复外层。 */
    public static Session begin(String module) {
        Session s = new Session(module, CURRENT.get());
        CURRENT.set(s);
        return s;
    }

    /** 收尾：恢复外层会话（无外层则清空），会话数据已由调用方读取。 */
    public static void end(Session s) {
        if (s != null) {
            CURRENT.set(s.parent);
        }
    }

    /** 记录一次 RPC 调用耗时；当前线程无模块会话时直接忽略。 */
    public static void onRpc(long costMs) {
        Session s = CURRENT.get();
        if (s != null) {
            s.count++;
            s.costMs += Math.max(0L, costMs);
        }
        // 看门狗活动源：任务主线程每次 RPC 完成即视为「模块仍在推进」，
        // 供 ModelTask 的静默看门狗区分「正常慢」与「卡死无产出」
        ModelTask.touchActivity();
    }
}
