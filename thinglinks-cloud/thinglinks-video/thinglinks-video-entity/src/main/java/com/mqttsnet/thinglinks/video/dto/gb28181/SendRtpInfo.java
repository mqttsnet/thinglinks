package com.mqttsnet.thinglinks.video.dto.gb28181;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.RequestPushStreamMsg;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.InviteStreamTypeEnum;
import lombok.Data;

@Data
public class SendRtpInfo {

    /**
     * 推流ip
     */
    private String host;

    /**
     * 推流端口
     */
    private int port;

    /**
     * 推流标识
     */
    private String ssrc;

    /**
     * 目标平台或设备的编号
     */
    private String targetId;

    /**
     * 目标平台或设备的名称
     */
    private String targetName;

    /**
     * 是否是发送给上级平台
     */
    private boolean sendToPlatform;

    /**
     * 直播流的应用名
     */
    private String app;

    /**
     * 通道id
     */
    private String channelIdentification;

    /** 200 前授权快照中的底层设备编号；ACK 需重查并精确匹配。 */
    private String sourceDeviceIdentification;

    /** 200 前授权快照中的底层通道编号；ACK 需重查并精确匹配。 */
    private String sourceChannelIdentification;

    /**
     * 推流状态
     * 0 等待设备推流上来
     * 1 等待上级平台回复ack
     * 2 ACK已认领，媒体启动中/结果待确认
     * 3 推流中
     * 4-8 终止清理内部检查点（禁止业务层自行写入）
     */
    private int status = 0;


    /**
     * 设备推流的streamId
     */
    private String stream;

    /**
     * 是否为tcp
     */
    private boolean tcp;

    /**
     * 是否为tcp主动模式
     */
    private boolean tcpActive;

    /**
     * 自己推流使用的IP
     */
    private String localIp;

    /**
     * 自己推流使用的端口
     */
    private int localPort;

    /**
     * 使用的流媒体
     */
    private String mediaIdentification;

    /**
     * 使用的服务的ID
     */
    private String serverId;

    /**
     *  invite 的 callId
     */
    private String callId;

    /**
     *  invite 的 fromTag
     */
    private String fromTag;

    /**
     *  invite 的 toTag
     */
    private String toTag;

    /** 原始上级 INVITE 的 CSeq；2xx ACK 必须使用同一序号。 */
    private long originalInviteCseq;

    /** 已接受的对端 dialog CSeq；BYE 等后续请求必须严格递增。 */
    private long remoteDialogCseq;

    /** 原始上级 SDP {@code y=}，用于区分合法重传与变体/re-INVITE。 */
    private String offerSsrc;

    /** WAIT_ACK 的持久截止时间（epoch millis），供进程重启后恢复超时清理。 */
    private long ackDeadlineEpochMillis;

    /** ACK 启动尝试的 fencing token；仅同 token 可把 STARTING 补记为 SENDING。 */
    private String startAttemptId;

    /** STARTING 的持久截止时间（epoch millis），供reconciler探测外部发送状态。 */
    private long startDeadlineEpochMillis;

    /** 会话创建时间（epoch millis）。 */
    private long createdAtEpochMillis;

    /** 最近一次持久状态变更时间（epoch millis）。 */
    private long updatedAtEpochMillis;

    /** 创建会话时的数据组织；后台恢复清理必须显式重装该组织上下文。 */
    private Long createdOrgId;

    /** 经过直连门禁校验的上级 SIP Contact IP 字面量。 */
    private String remoteSipHost;

    /** 经过直连门禁校验的上级 SIP Contact 端口。 */
    private int remoteSipPort;

    /** 经过直连门禁校验的上级 SIP Contact transport（udp/tcp）。 */
    private String remoteSipTransport;

    /** 发送200时实际使用的本地SIP地址快照，恢复BYE不得重新选择默认配置。 */
    private String localSipHost;

    /** 发送200时实际使用的本地SIP端口快照。 */
    private int localSipPort;

    /** 发送200时请求租户的SIP domain快照。 */
    private String localSipDomain;

    /** 本地SIP transport快照。 */
    private String localSipTransport;

    /** 首次200使用的我方级联设备国标编号；配置变化后旧dialog仍复用此身份。 */
    private String localPlatformDeviceGbId;

    /** SSRC 与发送端口共享的唯一资源租约代次。 */
    private String resourceLeaseId;

    /**
     * 发送时，rtp的pt（uint8_t）,不传时默认为96
     */
    private int pt = 96;

    /**
     * 发送时，rtp的负载类型。为true时，负载为ps；为false时，为es；
     */
    private boolean usePs = true;

    /**
     * 当usePs 为false时，有效。为1时，发送音频；为0时，发送视频；不传时默认为0
     */
    private boolean onlyAudio = false;

    /**
     * 是否开启rtcp保活
     */
    private boolean rtcp = false;


    /**
     * 播放类型
     */
    private InviteStreamTypeEnum playType;

    /**
     * 发流的同时收流
     */
    private String receiveStream;

    /**
     * 上级的点播类型
     */
    private String sessionName;

    public static SendRtpInfo getInstance(RequestPushStreamMsg requestPushStreamMsg) {
        SendRtpInfo sendRtpItem = new SendRtpInfo();
        sendRtpItem.setMediaIdentification(requestPushStreamMsg.getMediaIdentification());
        sendRtpItem.setApp(requestPushStreamMsg.getApp());
        sendRtpItem.setStream(requestPushStreamMsg.getStream());
        sendRtpItem.setHost(requestPushStreamMsg.getHost());
        sendRtpItem.setPort(requestPushStreamMsg.getPort());
        sendRtpItem.setSsrc(requestPushStreamMsg.getSsrc());
        sendRtpItem.setTcp(requestPushStreamMsg.isTcp());
        sendRtpItem.setLocalPort(requestPushStreamMsg.getSrcPort());
        sendRtpItem.setPt(requestPushStreamMsg.getPt());
        sendRtpItem.setUsePs(requestPushStreamMsg.isPs());
        sendRtpItem.setOnlyAudio(requestPushStreamMsg.isOnlyAudio());
        return sendRtpItem;

    }

    public static SendRtpInfo getInstance(String app, String stream, String ssrc, String dstIp, Integer dstPort, boolean tcp, int sendLocalPort, Integer pt) {
        SendRtpInfo sendRtpItem = new SendRtpInfo();
        sendRtpItem.setApp(app);
        sendRtpItem.setStream(stream);
        sendRtpItem.setSsrc(ssrc);
        sendRtpItem.setTcp(tcp);
        sendRtpItem.setLocalPort(sendLocalPort);
        sendRtpItem.setHost(dstIp);
        sendRtpItem.setPort(dstPort);
        if (pt != null) {
            sendRtpItem.setPt(pt);
        }

        return sendRtpItem;
    }

    public static SendRtpInfo getInstance(Integer localPort, VideoMediaServerResultDTO mediaServer, String ip, Integer port, String ssrc,
                                          String deviceIdentification, String platformId, String channelIdentification, Boolean isTcp, Boolean rtcp,
                                          String serverId) {
        if (localPort == 0) {
            return null;
        }
        SendRtpInfo sendRtpItem = new SendRtpInfo();
        sendRtpItem.setHost(ip);
        if (port != null) {
            sendRtpItem.setPort(port);
        }

        sendRtpItem.setSsrc(ssrc);
        if (deviceIdentification != null) {
            sendRtpItem.setTargetId(deviceIdentification);
            sendRtpItem.setSendToPlatform(false);
        } else {
            sendRtpItem.setTargetId(platformId);
            sendRtpItem.setSendToPlatform(true);
        }
        sendRtpItem.setChannelIdentification(channelIdentification);
        sendRtpItem.setTcp(isTcp);
        sendRtpItem.setRtcp(rtcp);
        sendRtpItem.setApp("rtp");
        sendRtpItem.setLocalPort(localPort);
        sendRtpItem.setServerId(serverId);
        sendRtpItem.setMediaIdentification(mediaServer.getMediaIdentification());
        return sendRtpItem;
    }

    @Override
    public String toString() {
        return "SendRtpItem{" +
               "host='" + host + '\'' +
               ", port=" + port +
               ", ssrc='" + ssrc + '\'' +
               ", targetId='" + targetId + '\'' +
               ", app='" + app + '\'' +
               ", channelIdentification='" + channelIdentification + '\'' +
               ", status=" + status +
               ", stream='" + stream + '\'' +
               ", tcp=" + tcp +
               ", tcpActive=" + tcpActive +
               ", localIp='" + localIp + '\'' +
               ", localPort=" + localPort +
               ", mediaIdentification='" + mediaIdentification + '\'' +
               ", serverId='" + serverId + '\'' +
               ", CallId='" + callId + '\'' +
               ", fromTag='" + fromTag + '\'' +
               ", toTag='" + toTag + '\'' +
               ", pt=" + pt +
               ", usePs=" + usePs +
               ", onlyAudio=" + onlyAudio +
               ", rtcp=" + rtcp +
               ", playType=" + playType +
               ", receiveStream='" + receiveStream + '\'' +
               ", sessionName='" + sessionName + '\'' +
               '}';
    }


}
