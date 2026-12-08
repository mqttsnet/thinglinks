package com.mqttsnet.thinglinks.video.dto.gb28181.audio;

import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 跨请求、跨实例保存的语音对讲会话纯数据。
 *
 * @author mqttsnet
 * @since 1.0.9
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AudioBroadcastSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String STAGE_CREATING = "CREATING";
    public static final String STAGE_WAITING = "WAITING";
    public static final String STAGE_STARTING = "STARTING";
    public static final String STAGE_ACTIVE = "ACTIVE";
    public static final String STAGE_TERMINAL = "TERMINAL";

    /** Device INVITE resources have been durably bound but media has not started. */
    public static final String RESOURCE_STAGE_BOUND = "BOUND";
    /** This exact {@code startAttemptId} owns the external RTP-start attempt. */
    public static final String RESOURCE_STAGE_STARTING = "STARTING";
    /** RTP start was committed for the bound dialog/resources. */
    public static final String RESOURCE_STAGE_ACTIVE = "ACTIVE";
    /** Cleanup is in progress and the durable owner indexes must be retained. */
    public static final String RESOURCE_STAGE_STOPPING = "STOPPING";
    /** Every external cleanup checkpoint has been committed. */
    public static final String RESOURCE_STAGE_RELEASED = "RELEASED";

    private Long tenantId;
    private Long createdOrgId;
    private Long broadcastSn;
    private long waitDeadlineEpochMillis;
    private long updatedAtEpochMillis;
    private long nextActionEpochMillis;
    /** Monotonic API-session CAS version; WAITING creation starts at 1. */
    private long stateVersion;
    /** Monotonic durable-recovery CAS version; recovery-only reschedules increment this value. */
    private long recoveryVersion;
    private String lifecycleStage;
    private boolean broadcastPushAfterAck;
    private boolean talkUsePs;

    /**
     * 会话所属的接入协议。
     *
     * <p><b>为 null 时按国标处理</b>：这个字段是后加的，Redis 里已经存在的会话反序列化出来就是 null，
     * 默认成别的协议会让存量会话在恢复时走错分支。取值用 {@link #resolvedAccessProtocol()}，别直接读字段。
     */
    private String accessProtocol;

    private String deviceIdentification;
    private String channelIdentification;
    private String mediaIdentification;
    private String app;
    private String stream;
    private boolean isFromPlatform;
    private AudioBroadcastCatchStatusEnum status;
    private SipTransactionInfo sipTransactionInfo;
    private String sessionId;
    private String createdAt;
    private String connectedAt;
    private String playCallId;

    /*
     * Device-originated INVITE/dialog and media resource snapshot. These fields intentionally
     * contain only immutable scalar data needed by another JVM to continue or clean up the
     * session; no SIP request/response, callback, media-server DTO, bearer or verifier is stored.
     */
    private String inviteCallId;
    private String remoteFromTag;
    private String localToTag;
    /** Normalized original device Contact, retained as the future dialog remote target. */
    private String remoteContactUri;
    /** Normalized original INVITE From URI, retained as the future dialog To URI. */
    private String remoteFromUri;
    /** Normalized original INVITE To URI, retained as the future dialog From URI. */
    private String localToUri;
    /** Exact normalized local Contact URI emitted by the INVITE 200 responder. */
    private String localContactUri;
    private long originalInviteCseq;
    private long remoteDialogCseq;
    private long localDialogCseq;
    /** Frozen local in-dialog BYE CSeq; zero until cleanup preparation wins. */
    private long localByeCseq;
    /** Frozen RFC 3261 branch used by every retry/restart of the local BYE. */
    private String localByeBranch;
    private boolean localByePrepared;
    /** Handoff checkpoint only; this does not mean the remote peer returned 200. */
    private boolean localByeDispatched;
    private String remoteSipHost;
    private int remoteSipPort;
    private String remoteSipTransport;
    private String localSipId;
    private String localSipHost;
    /** Frozen media SDP address; it may differ from the SIP Contact host. */
    private String localRtpHost;
    /** SHA-256 of the exact raw SDP offer that established this dialog. */
    private String offerSdpSha256;
    private int localSipPort;
    private String localSipDomain;
    private String localSipTransport;
    private String ssrc;
    /** Optional device-offer {@code y=} value retained for audit/retransmission matching only. */
    private String peerSsrc;
    private int localRtpPort;
    private String remoteRtpHost;
    private int remoteRtpPort;
    private int payloadType;
    private boolean tcp;
    private boolean tcpActive;
    private boolean onlyAudio;
    private String resourceStage;
    /** Durable cleanup intent: the recovery branch already proved the RTP sender absent. */
    private boolean cleanupSenderAlreadyStopped;
    private boolean stopCompleted;
    private boolean portReleasePrepared;
    private boolean ssrcReleasePrepared;

    /**
     * 当前 publish-token reservation 的随机 attempt 标识；只用于恢复/fencing，
     * 不含 publish token 或 token verifier。
     */
    private String publishAttemptId;
    /**
     * 唯一 RTP-start claim 的随机 fencing 标识；仅用于判定 session CAS 的响应不确定性，
     * 不含 publish token、verifier 或任何媒体凭据。
     */
    private String startAttemptId;
    private boolean publishReady;
    private boolean deviceReady;
    private boolean rtpStarted;
    private String errorCode;
    private String errorMsg;

    /**
     * 取会话的接入协议，兼容字段出现之前落库的会话。
     *
     * @return 接入协议取值；未记录时返回国标
     */
    public String resolvedAccessProtocol() {
        return (accessProtocol == null || accessProtocol.isBlank())
                ? com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum.GB28181.getValue()
                : accessProtocol;
    }

    /**
     * 是否国标会话。
     *
     * @return 是国标返回 true
     */
    public boolean isGb28181Session() {
        return com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum.GB28181
                .getValue().equalsIgnoreCase(resolvedAccessProtocol());
    }
}
