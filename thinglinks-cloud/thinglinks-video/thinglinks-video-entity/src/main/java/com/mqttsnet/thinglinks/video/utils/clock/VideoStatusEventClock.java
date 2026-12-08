package com.mqttsnet.thinglinks.video.utils.clock;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 设备在线状态事件的因果时钟（HLC）。
 *
 * <p>取物理毫秒作高位、同毫秒内的逻辑序号作低位，既保证严格单调，又贴近真实时间——
 * 跨进程比较时不需要共享状态，各自的物理时钟接近即可。
 *
 * <p>用途是给状态写入做 event-time 的 CAS 基准：每一次状态变更——注册、心跳、注销、
 * 超时判定、强制下线——都取一个新时钟，只有严格大于库内值时才允许改写状态。
 * 没有它的话，谁最后写谁赢，而定时任务总是最后写，设备会被稳定判成离线。
 *
 * <p>超时判定同样带新时钟，因此它与真实事件是公平竞争而非无条件让步：判定期间若有心跳
 * 落库，心跳的时钟更大，超时那次写入会被 CAS 拒绝；反之若超时先写入，随后的心跳也能
 * 正常把设备改回在线。仲裁完全由时钟先后决定，调用方不需要再叠加"原状态是什么"
 * "心跳时间够不够旧"这类条件——那些条件是在用写库顺序模拟因果，而因果已经由时钟表达。
 *
 * @author mqttsnet
 */
public final class VideoStatusEventClock {

    /** 低 16 位留给同一毫秒内的事件序号，高位是毫秒时间戳。 */
    private static final int LOGICAL_BITS = 16;

    private static final AtomicLong STATE = new AtomicLong();

    private VideoStatusEventClock() {
    }

    /**
     * 取下一个严格单调递增的事件时钟。
     *
     * <p>物理时钟回拨时不会倒退：退化为在前值上加一，直到物理时间重新超过它。
     */
    public static long next() {
        while (true) {
            long previous = STATE.get();
            long physical = System.currentTimeMillis() << LOGICAL_BITS;
            long candidate = Math.max(previous + 1, physical);
            if (STATE.compareAndSet(previous, candidate)) {
                return candidate;
            }
        }
    }
}
