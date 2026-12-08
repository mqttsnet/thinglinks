package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipCommandTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformInviteService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpExecutorConfiguration;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import javax.sip.message.Response;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;

/** Receives device talk and superior-platform Play INVITEs without blocking JAIN listener threads. */
@Slf4j
@Component
public class InviteRequestProcessor extends SIPRequestProcessorParent
        implements InitializingBean, ISIPRequestProcessor {

    private final SIPProcessorObserver observer;
    private final SuperiorPlatformInviteService inviteService;
    private final ContextAwareExecutor contextAwareExecutor;
    @Qualifier(OutboundRtpExecutorConfiguration.ADMISSION_EXECUTOR_BEAN)
    private final ThreadPoolExecutor outboundRtpExecutor;

    @Autowired
    public InviteRequestProcessor(SIPProcessorObserver observer,
                                  SuperiorPlatformInviteService inviteService,
                                  ContextAwareExecutor contextAwareExecutor,
                                  @Qualifier(OutboundRtpExecutorConfiguration.ADMISSION_EXECUTOR_BEAN)
                                  ThreadPoolExecutor outboundRtpExecutor) {
        this.observer = observer;
        this.inviteService = inviteService;
        this.contextAwareExecutor = contextAwareExecutor;
        this.outboundRtpExecutor = outboundRtpExecutor;
    }

    @Override
    public void afterPropertiesSet() {
        observer.addRequestProcessorUnique(SipCommandTypeEnum.INVITE.getValue(), this);
    }

    @Override
    public void process(RequestEvent event) {
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        SIPRequest request = (SIPRequest) event.getRequest();
        // responseAck(100) creates the local To-tag. Preserve whether the inbound request already
        // carried one so the worker can reject unsupported in-dialog re-INVITEs.
        String originalToTag = request.getToHeader() == null
                ? null : request.getToHeader().getTag();
        try {
            // This must be the first potentially observable action; tenant/cache/DB work follows it.
            responseAck(request, Response.TRYING);
        } catch (Exception tryingFailure) {
            log.warn("[国标级联] INVITE 100 Trying发送失败: callId={}", callId(request));
            return;
        }

        final TenantSipConfig tenantConfig;
        try {
            tenantConfig = routeTenant(request);
        } catch (RuntimeException tenantFailure) {
            log.warn("[国标级联] INVITE租户路由失败: callId={}, error={}", callId(request),
                    SensitiveLogSanitizer.sanitize(tenantFailure.getMessage()));
            respond(request, Response.SERVICE_UNAVAILABLE, "SIP tenant routing unavailable");
            return;
        }

        log.info("[SIP IN] method=INVITE, from={}, callId={}, cseq={}",
                safeFrom(request), callId(request),
                request.getCSeqHeader() == null ? null : request.getCSeqHeader().getSeqNumber());
        try {
            CompletableFuture<Void> task = contextAwareExecutor.executeWithContext(() -> {
                inviteService.handleInvite(request, tenantConfig,
                        new SuperiorPlatformInviteService.SipResponder() {
                            @Override
                            public void respond(int status, String reason) throws Exception {
                                responseAck(request, status, reason);
                            }

                            @Override
                            public void respondSdp(String sdp, VideoPlatformInfo contactPlatform)
                                    throws Exception {
                                responseSdpAck(request, sdp, contactPlatform);
                            }

                            @Override
                            public void respondTalkSdp(String sdp) throws Exception {
                                responseSdpAck(request, sdp, tenantConfig);
                            }
                        }, originalToTag);
                return null;
            }, outboundRtpExecutor);
            task.exceptionally(failure -> {
                log.warn("[国标级联] INVITE异步处理失败: callId={}, error={}", callId(request),
                        SensitiveLogSanitizer.sanitize(failure.getMessage()));
                return null;
            });
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] INVITE异步任务提交失败: callId={}", callId(request));
            respond(request, Response.SERVICE_UNAVAILABLE, "cascade worker unavailable");
        }
    }

    TenantSipConfig routeTenant(SIPRequest request) {
        handlerTenantId(request);
        return resolveTenantSipConfig();
    }

    private void respond(SIPRequest request, int status, String reason) {
        try {
            responseAck(request, status, reason);
        } catch (Exception responseFailure) {
            log.warn("[国标级联] INVITE应答失败: status={}, callId={}", status, callId(request));
        }
    }

    private String safeFrom(SIPRequest request) {
        try {
            return SipUtils.getUserIdFromFromHeader(request);
        } catch (RuntimeException invalid) {
            return "?";
        }
    }

    private String callId(SIPRequest request) {
        return request == null || request.getCallIdHeader() == null
                ? "?" : request.getCallIdHeader().getCallId();
    }
}
