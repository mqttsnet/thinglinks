package com.mqttsnet.thinglinks.common.aspect;


import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;

import java.util.Set;

/**
 * 操作日志使用spring event异步入库
 *
 * @author mqttsnet
 * @date 2019-07-01 15:15
 */
@Slf4j
@Aspect
@RequiredArgsConstructor
public class LampLogAspect extends BaseLogAspect {
    /**
     * Exact whole-type denylist for entry points whose bare String parameters/results are credentials.
     * DTO masking is deliberately not a security boundary: these invocations never emit args/results
     * or exception text, even when recordLampArgs/recordLampResult are enabled.
     */
    private static final Set<String> SENSITIVE_INVOCATION_TYPES = Set.of(
            "com.mqttsnet.thinglinks.video.controller.anytenant.ZlmHookAnyTenantController",
            "com.mqttsnet.thinglinks.video.controller.media.VideoMediaServerController",
            "com.mqttsnet.thinglinks.video.controller.stream.BroadcastController",
            "com.mqttsnet.thinglinks.video.controller.media.VideoStreamProxyController",
            "com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService",
            "com.mqttsnet.thinglinks.video.service.stream.BroadcastService",
            "com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService",
            "com.mqttsnet.thinglinks.video.service.anytenant.impl.ZlmMediaServerOpenAnyTenantServiceImpl",
            "com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService",
            "com.mqttsnet.thinglinks.video.service.media.impl.VideoMediaServerServiceImpl",
            "com.mqttsnet.thinglinks.video.service.media.MediaNodeServerService",
            "com.mqttsnet.thinglinks.video.service.media.impl.MediaNodeServerServiceImpl",
            "com.mqttsnet.thinglinks.video.service.media.VideoStreamProxyService",
            "com.mqttsnet.thinglinks.video.service.media.impl.VideoStreamProxyServiceImpl",
            "com.mqttsnet.thinglinks.video.service.stream.StreamInfoService");

    private final SystemProperties systemProperties;

    /***
     * 定义controller切入点拦截规则：拦截标记SysLog注解和指定包下的方法
     * 2个表达式加起来才能拦截所有Controller 或者继承了BaseController的方法
     *
     * execution(public * com.mqttsnet.thinglinks.*.*(..)) 解释：
     * 第一个* 任意返回类型
     * 第二个* com.mqttsnet.thinglinks 包下的所有类
     * 第三个* 类下的所有方法
     * ()中间的.. 任意参数
     *
     */
    @Pointcut("execution(* com.mqttsnet.thinglinks..controller..*.*(..)) || execution(* com.mqttsnet.thinglinks..service..*.*(..)) " +
              "|| execution(* com.mqttsnet.thinglinks..biz..*.*(..))")
    public void lampLogAspect() {

    }

    @Around("lampLogAspect()")
    public Object invoke(ProceedingJoinPoint joinPoint) throws Throwable {
        String logTraceId = ContextUtil.getLogTraceId() == null ? StrPool.EMPTY : ContextUtil.getLogTraceId();
        String types = getParamTypes(joinPoint);
        boolean sensitiveInvocation = isSensitiveInvocation(joinPoint);

        outArgsLog(joinPoint, logTraceId, types, joinPoint.getArgs(),
                !sensitiveInvocation && Boolean.TRUE.equals(systemProperties.getRecordLampArgs()));
        long start = System.currentTimeMillis();
        try {
            Object retVal = joinPoint.proceed();
            outResultLog(joinPoint, logTraceId, types, start, retVal,
                    !sensitiveInvocation && Boolean.TRUE.equals(systemProperties.getRecordLampResult()));
            return retVal;
        } catch (Exception e) {
            if (sensitiveInvocation) {
                log.error("<<<< [traceId:{}] {}.{}({}) failed... {} ms, errorType={}",
                        logTraceId, joinPoint.getSignature().getDeclaringType(),
                        joinPoint.getSignature().getName(), types,
                        System.currentTimeMillis() - start, e.getClass().getName());
            } else {
                log.error("<<<< [traceId:{}] {}.{}({}) end... {} ms", logTraceId,
                        joinPoint.getSignature().getDeclaringType(),
                        joinPoint.getSignature().getName(), types,
                        System.currentTimeMillis() - start, e);
            }
            throw e;
        }
    }

    static boolean isSensitiveInvocation(ProceedingJoinPoint joinPoint) {
        return joinPoint != null && joinPoint.getSignature() != null
                && SENSITIVE_INVOCATION_TYPES.contains(
                joinPoint.getSignature().getDeclaringType().getName());
    }

}
