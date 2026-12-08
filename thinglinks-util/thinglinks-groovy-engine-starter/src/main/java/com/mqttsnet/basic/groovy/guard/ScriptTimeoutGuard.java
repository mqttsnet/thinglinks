package com.mqttsnet.basic.groovy.guard;

/**
 * 脚本执行超时守卫。
 *
 * <p>编译期由 {@code TimeoutCustomizer} 在每个循环体的开头注入一次 {@link #check()} 调用，
 * 运行期比对当前线程的截止时间，超时即抛出 {@link ScriptTimeoutException} 中断脚本。
 *
 * <p>之所以采用「编译期注入检查点」而非线程池加 {@code Future.cancel(true)}：
 * Groovy 脚本中的 {@code while(true)} 这类纯 CPU 循环不响应线程中断，
 * 取消只能让调用方不再等待，脚本线程本身仍会持续占用；只有在循环体内主动检查才能真正终止。
 *
 * <p>截止时间保存在 {@link ThreadLocal}，由执行器在脚本运行前后成对调用
 * {@link #start(long)} 与 {@link #clear()}；未设置截止时间时 {@link #check()} 不做任何限制，
 * 因此脚本在引擎之外被直接调用时不受影响。
 *
 * @author mqttsnet
 */
public final class ScriptTimeoutGuard {

    private static final ThreadLocal<Long> DEADLINE = new ThreadLocal<>();

    private ScriptTimeoutGuard() {
    }

    /**
     * 开始计时。
     *
     * @param timeoutMillis 允许执行的毫秒数，小于等于 0 表示不限制
     */
    public static void start(long timeoutMillis) {
        if (timeoutMillis <= 0) {
            DEADLINE.remove();
            return;
        }
        DEADLINE.set(System.nanoTime() + timeoutMillis * 1_000_000L);
    }

    /**
     * 清除计时，必须在脚本执行结束后调用，避免线程复用时把截止时间带给下一次执行。
     */
    public static void clear() {
        DEADLINE.remove();
    }

    /**
     * 超时检查点，由编译期注入的字节码调用。
     *
     * @throws ScriptTimeoutException 已超过截止时间
     */
    public static void check() {
        Long deadline = DEADLINE.get();
        if (deadline != null && System.nanoTime() > deadline) {
            DEADLINE.remove();
            throw new ScriptTimeoutException("脚本执行超时，已被强制中断");
        }
    }

    /**
     * 当前线程是否处于计时状态，供测试与诊断使用。
     */
    public static boolean isCounting() {
        return DEADLINE.get() != null;
    }
}
