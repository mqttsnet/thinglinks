package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.slf4j.MDC;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;

/** Claims and sends one durable RecordInfo outbox delivery with at-least-once semantics. */
@Slf4j
@Service
public class CascadeRecordInfoDispatchService {

    private final CascadeRecordQueryManager queries;
    private final CascadeRecordInfoAuthorizationService authorization;
    private final GbProtocolAdapterFactory adapters;
    private final SipMessageBuilder messages;
    private final SIPSender sender;
    private final Executor executor;

    public CascadeRecordInfoDispatchService(
            CascadeRecordQueryManager queries,
            CascadeRecordInfoAuthorizationService authorization,
            GbProtocolAdapterFactory adapters,
            SipMessageBuilder messages,
            SIPSender sender,
            @Qualifier(CascadeRecordInfoExecutorConfiguration.EXECUTOR_BEAN) Executor executor) {
        this.queries = Objects.requireNonNull(queries, "queries");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.adapters = Objects.requireNonNull(adapters, "adapters");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Non-blocking fast path; rejection is safe because the READY delivery remains durable. */
    public boolean submit(CascadeRecordQuery query, String deliveryId) {
        if (query == null || deliveryId == null) return false;
        try {
            CascadeRecordQuery snapshot = query.toBuilder().build();
            executor.execute(() -> withContext(snapshot, () -> dispatch(snapshot, deliveryId)));
            return true;
        } catch (RuntimeException rejected) {
            log.warn("RecordInfo outbox任务提交失败，等待reconcile: queryId={}", query.getQueryId());
            return false;
        }
    }

    public DispatchAttempt dispatch(CascadeRecordQuery query, String deliveryId) {
        CascadeRecordQueryManager.ClaimDecision decision;
        try {
            decision = queries.claimPacket(query.getDownstreamDeviceId(),
                    query.getDownstreamSn(), deliveryId);
        } catch (CascadeRecordQueryManager.CorruptDeliveryException corruptPayload) {
            try {
                if (queries.remove(query)) return DispatchAttempt.CANCELLED;
            } catch (RuntimeException cleanupFailure) {
                corruptPayload.addSuppressed(cleanupFailure);
            }
            log.warn("RecordInfo损坏outbox取消失败，等待TTL: queryId={}", query.getQueryId());
            return DispatchAttempt.RETRY;
        } catch (RuntimeException claimFailure) {
            log.warn("RecordInfo outbox认领失败: queryId={}, error={}", query.getQueryId(),
                    SensitiveLogSanitizer.sanitize(claimFailure.getMessage()));
            return DispatchAttempt.RETRY;
        }
        if (decision.status() != CascadeRecordQueryManager.ClaimStatus.CLAIMED) {
            return decision.status() == CascadeRecordQueryManager.ClaimStatus.SENT
                    ? DispatchAttempt.SENT : decision.status() == CascadeRecordQueryManager.ClaimStatus.STALE
                    ? DispatchAttempt.STALE : DispatchAttempt.BUSY;
        }
        return sendClaim(decision.claim());
    }

    private DispatchAttempt sendClaim(CascadeRecordQueryManager.DeliveryClaim claim) {
        PreparedSend prepared;
        try {
            CascadeRecordQuery mapping = claim.query();
            authorization.requireCurrent(mapping);
            GbProtocolVersionEnum version = GbProtocolVersionEnum
                    .fromValue(mapping.getUpstreamGbVersion())
                    .orElseThrow(() -> new IllegalStateException("unsupported GB version"));
            GbProtocolAdapter adapter = adapters.getAdapter(version)
                    .orElseThrow(() -> new IllegalStateException("GB adapter is unavailable"));
            RecordInfo upper = upperPacket(mapping, claim.payload());
            String xml = adapter.buildRecordInfoResponseXml(upper);
            TenantSipConfig local = localSnapshot(mapping);
            CallIdHeader callId = sender.getNewCallIdHeader(
                    mapping.getLocalSipHost(), mapping.getUpstreamTransport());
            if (callId == null) throw new IllegalStateException("RecordInfo Call-ID is unavailable");
            Request request = messages.buildMessageRequest(
                    mapping.getUpstreamPlatformGbId(), mapping.getUpstreamServerIp(),
                    mapping.getUpstreamServerPort(), mapping.getUpstreamTransport(),
                    xml, callId, local, adapter.getEncoding());
            prepared = new PreparedSend(mapping.getLocalSipHost(), request);
        } catch (CascadeRecordInfoAuthorizationService.AuthorizationException denied) {
            return cancelOwner(claim, denied);
        } catch (IllegalArgumentException poisonPayload) {
            return cancelOwner(claim, poisonPayload);
        } catch (Exception definitelyNotSent) {
            releaseReady(claim, definitelyNotSent);
            return DispatchAttempt.RETRY;
        }

        try {
            sender.transmitRequest(prepared.localHost(), prepared.request());
        } catch (Exception unknown) {
            markUnknown(claim, unknown);
            return DispatchAttempt.UNKNOWN;
        }
        try {
            CascadeRecordQueryManager.DispatchDecision checkpoint = queries.markDispatched(claim);
            return checkpoint.status() == CascadeRecordQueryManager.DispatchStatus.FINISHED
                    ? DispatchAttempt.FINISHED : checkpoint.status()
                    == CascadeRecordQueryManager.DispatchStatus.SENT
                    ? DispatchAttempt.SENT : DispatchAttempt.UNKNOWN;
        } catch (RuntimeException checkpointUnknown) {
            markUnknown(claim, checkpointUnknown);
            return DispatchAttempt.UNKNOWN;
        }
    }

    private void releaseReady(CascadeRecordQueryManager.DeliveryClaim claim, Exception failure) {
        try {
            queries.releasePreSend(claim);
        } catch (RuntimeException releaseFailure) {
            failure.addSuppressed(releaseFailure);
        }
        log.warn("RecordInfo outbox发送前校验失败，等待重试: queryId={}, error={}",
                claim.query().getQueryId(),
                SensitiveLogSanitizer.sanitize(failure.getMessage()));
    }

    private DispatchAttempt cancelOwner(CascadeRecordQueryManager.DeliveryClaim claim,
                                        RuntimeException reason) {
        try {
            if (queries.remove(claim.query())) {
                log.info("RecordInfo outbox已取消: queryId={}", claim.query().getQueryId());
                return DispatchAttempt.CANCELLED;
            }
        } catch (RuntimeException cleanupFailure) {
            reason.addSuppressed(cleanupFailure);
        }
        releaseReady(claim, reason);
        return DispatchAttempt.RETRY;
    }

    private void markUnknown(CascadeRecordQueryManager.DeliveryClaim claim, Exception failure) {
        try {
            queries.markOutcomeUnknown(claim);
        } catch (RuntimeException checkpointFailure) {
            failure.addSuppressed(checkpointFailure);
        }
        log.warn("RecordInfo outbox发送结果不确定: queryId={}, error={}",
                claim.query().getQueryId(),
                SensitiveLogSanitizer.sanitize(failure.getMessage()));
    }

    private RecordInfo upperPacket(CascadeRecordQuery mapping, RecordInfo bottom) {
        List<RecordInfo.RecordItem> items = bottom.getRecordList() == null ? List.of()
                : bottom.getRecordList().stream().map(item -> RecordInfo.RecordItem.builder()
                .deviceIdentification(mapping.getExposedChannelId())
                .name(item.getName()).filePath(item.getFilePath()).address(item.getAddress())
                .startTime(item.getStartTime()).endTime(item.getEndTime())
                .secrecy(item.getSecrecy()).type(item.getType())
                .recorderId(item.getRecorderId()).fileSize(item.getFileSize()).build()).toList();
        return RecordInfo.builder().deviceIdentification(mapping.getExposedChannelId())
                .channelIdentification(mapping.getExposedChannelId())
                .sn(mapping.getUpstreamSn()).sumNum(bottom.getSumNum())
                .recordList(items).build();
    }

    private TenantSipConfig localSnapshot(CascadeRecordQuery mapping) {
        return TenantSipConfig.builder().sipId(mapping.getLocalSipId())
                .domain(mapping.getLocalSipDomain())
                .host(mapping.getLocalSipHost())
                .port(mapping.getLocalSipPort()).build();
    }

    private void withContext(CascadeRecordQuery query, Runnable action) {
        Map<String, String> previousContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        TenantSipConfig previousSip = TenantSipConfigHolder.get();
        try {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            ContextUtil.setTenantId(query.getTenantId());
            ContextUtil.setCurrentCompanyId(query.getCreatedOrgId());
            ContextUtil.setCurrentDeptId(query.getCreatedOrgId());
            ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
            TenantSipConfigHolder.set(localSnapshot(query));
            action.run();
        } finally {
            ContextUtil.remove();
            MDC.clear();
            TenantSipConfigHolder.remove();
            if (!previousContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(previousContext));
            }
            if (previousMdc != null) MDC.setContextMap(new HashMap<>(previousMdc));
            if (previousSip != null) TenantSipConfigHolder.set(previousSip);
        }
    }

    public enum DispatchAttempt { SENT, FINISHED, BUSY, RETRY, UNKNOWN, STALE, CANCELLED }
    private record PreparedSend(String localHost, Request request) { }
}
