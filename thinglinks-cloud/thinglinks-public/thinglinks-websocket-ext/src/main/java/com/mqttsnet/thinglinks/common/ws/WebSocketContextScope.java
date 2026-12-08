package com.mqttsnet.thinglinks.common.ws;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * WebSocket 回调的上下文作用域。
 *
 * <p>WebSocket 回调与 HTTP 请求跑在同一个 Servlet 容器线程池上（{@code http-nio-*-exec-*}），
 * 但没有 {@code HeaderThreadLocalInterceptor} 那样的入口/出口钩子，因此两件事都要自己做：
 *
 * <ol>
 *   <li><b>入口注入链路 id</b>：日志格式里的 {@code %X{trace}} 取自 MDC，
 *       而 {@link ContextUtil#set} 会把值同步写入 MDC。不注入的话 WebSocket 日志的 trace 槽位是空的。</li>
 *   <li><b>出口清理</b>：{@link ContextUtil} 用的是普通 {@code ThreadLocal}，线程回池后残留值仍在。
 *       而 {@code HeaderThreadLocalInterceptor} 在请求头缺失时不会覆盖（{@link ContextUtil#set} 遇空值直接返回），
 *       于是 WebSocket 残留的 tenantId 会被同一线程上的后续请求读到。</li>
 * </ol>
 *
 * <p>用法：
 * <pre>{@code
 * @Override
 * protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
 *     try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
 *         // 业务逻辑
 *     }
 * }
 * }</pre>
 *
 * @author mqttsnet
 */
public final class WebSocketContextScope implements AutoCloseable {

    private static final WebSocketContextScope CALLBACK_CLEANUP_SCOPE =
            new WebSocketContextScope(null, null, false);

    private final Map<String, String> originalContext;
    private final Map<String, String> originalMdc;
    private final boolean restoreCaller;
    private boolean closed;

    private WebSocketContextScope(Map<String, String> originalContext,
                                  Map<String, String> originalMdc,
                                  boolean restoreCaller) {
        this.originalContext = originalContext;
        this.originalMdc = originalMdc;
        this.restoreCaller = restoreCaller;
    }

    /**
     * 开启作用域并注入新的链路 id。
     *
     * <p>每次回调都是一次独立的逻辑操作，因此不复用线程上已有的值。
     *
     * @return 作用域句柄，配合 try-with-resources 使用
     */
    public static WebSocketContextScope open() {
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        return CALLBACK_CLEANUP_SCOPE;
    }

    /**
     * Opens an isolated scheduled-callback scope from an immutable handshake identity.
     *
     * <p>The scheduler thread may have been used by unrelated work, so installation starts from
     * empty Context/MDC maps. Closing restores both caller maps exactly and is idempotent.
     */
    public static WebSocketContextScope open(WebSocketIdentitySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Map<String, String> callerContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        WebSocketContextScope scope = new WebSocketContextScope(
                callerContext,
                callerMdc == null ? null : new HashMap<>(callerMdc),
                true);
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(snapshot.tenantId());
            if (snapshot.companyId() != null) {
                ContextUtil.setCurrentCompanyId(snapshot.companyId());
            }
            if (snapshot.deptId() != null) {
                ContextUtil.setCurrentDeptId(snapshot.deptId());
            }
            ContextUtil.setUserId(snapshot.userId());
            ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            return scope;
        } catch (RuntimeException | Error e) {
            scope.restoreCaller();
            scope.closed = true;
            throw e;
        }
    }

    /**
     * 清理线程上的全部上下文，避免线程回池后污染后续请求。
     */
    @Override
    public void close() {
        if (!restoreCaller) {
            ContextUtil.remove();
            MDC.clear();
            return;
        }
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            restoreCaller();
        }
    }

    private void restoreCaller() {
        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setLocalMap(new HashMap<>(originalContext));
        if (originalMdc == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(originalMdc);
        }
    }
}
