package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Video-server internal endpoint for the current tenant's durable RTP recovery. */
@RestController
@RequestMapping("/inner/videoOutboundRtpRecovery")
@RequiredArgsConstructor
@Slf4j
public class VideoOutboundRtpRecoveryOpenInnerController {

    private static final String RECOVERY_FAILED_MESSAGE = "出站RTP会话恢复失败";

    private final OutboundRtpSessionService outboundRtpSessionService;

    @PostMapping("/recover")
    public R<Integer> recoverCurrentTenantSessions() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            return R.fail(RECOVERY_FAILED_MESSAGE);
        }
        try {
            return R.success(outboundRtpSessionService.recoverCurrentTenantSessions());
        } catch (Exception failure) {
            log.warn("出站RTP会话恢复失败: tenantId={}, error={}", tenantId,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
            return R.fail(RECOVERY_FAILED_MESSAGE);
        }
    }
}
