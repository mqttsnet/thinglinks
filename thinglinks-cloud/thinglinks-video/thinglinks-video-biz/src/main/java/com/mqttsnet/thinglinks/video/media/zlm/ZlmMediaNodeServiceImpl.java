package com.mqttsnet.thinglinks.video.media.zlm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.utils.MediaUrlUtils;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Description:
 * ZLMediaKit 流媒体节点服务实现。
 * 基于 ZLMediaKit 最新版本 RESTful API，提供完整的流媒体操作能力，
 * 包括 RTP 服务器管理、流操作、推流、拉流代理、截图、回放控制等。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@RequiredArgsConstructor
@Service
@DS(DsConstant.BASE_TENANT)
public class ZlmMediaNodeServiceImpl implements MediaNodeService {

    private final ZlmRestClient zlmRestClient;

    /**
     * ZLM 已由当前适配器明确实现的能力。
     */
    private static final Set<MediaServerCapabilityEnum> CAPABILITIES = Set.copyOf(EnumSet.of(
            MediaServerCapabilityEnum.RTP_SERVER,
            MediaServerCapabilityEnum.CLOSE_RTP_SERVER,
            MediaServerCapabilityEnum.SSRC_UPDATE,
            MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
            MediaServerCapabilityEnum.RTP_SEND_TALK,
            MediaServerCapabilityEnum.RTP_SEND_PASSIVE,
            MediaServerCapabilityEnum.STOP_SEND_RTP,
            MediaServerCapabilityEnum.STREAM_PROXY,
            MediaServerCapabilityEnum.MEDIA_LIST,
            MediaServerCapabilityEnum.MEDIA_INFO,
            MediaServerCapabilityEnum.PLAYBACK_SPEED,
            MediaServerCapabilityEnum.PLAYBACK_SEEK,
            MediaServerCapabilityEnum.LOAD_MP4,
            MediaServerCapabilityEnum.RTP_CHECK_CONTROL,
            MediaServerCapabilityEnum.SERVER_CONFIG,
            MediaServerCapabilityEnum.SERVER_RESTART,
            MediaServerCapabilityEnum.CONNECT_RTP_SERVER,
            MediaServerCapabilityEnum.LIST_RTP_SERVER,
            // RECORD_QUERY 不打开：本类只声明已验证可用的能力。
            MediaServerCapabilityEnum.RECORD_DELETE
    ));

    @Override
    public Set<MediaServerCapabilityEnum> getSupportedCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public String getServerType() {
        return VideoMediaServerTypeEnum.ZLM.getValue();
    }

    // ======================== 服务器管理 ========================

    @Override
    public boolean checkServerOnline(VideoMediaServer mediaServer) {
        var result = zlmRestClient.get(mediaServer, "getServerConfig", null);
        return result.isSuccess();
    }

    @Override
    public JSONObject getServerConfig(VideoMediaServer mediaServer) {
        var result = zlmRestClient.get(mediaServer, "getServerConfig", null);
        return result.isSuccess() ? result.getData() : null;
    }

    @Override
    public MediaApiResult restartServer(VideoMediaServer mediaServer) {
        return zlmRestClient.get(mediaServer, "restartServer", null);
    }

    /**
     * 实时采集 ZLM 性能指标。
     *
     * <p>采集策略：
     * <ul>
     *   <li><b>CPU</b>: getThreadsLoad → 线程平均负载</li>
     *   <li><b>流数量 + 网络吞吐</b>: getMediaList → 流数 + 逐流 bytesSpeed 求和（真实吞吐）</li>
     *   <li><b>内存</b>: getStatistic → 对象存量加权估算（ZLM 无直接内存 API）</li>
     * </ul>
     * 所有接口不可达时静默返回空值。</p>
     *
     * @param mediaServer 流媒体服务器信息
     * @return 实时性能指标 VO
     */
    @Override
    public VideoMediaServerMetricsResultVO getServerMetrics(VideoMediaServer mediaServer) {
        // CPU 负载（线程负载平均值）
        BigDecimal cpuUsage = fetchApiData(mediaServer, "getThreadsLoad")
                .map(json -> json.getJSONArray("data"))
                .filter(arr -> arr != null && !arr.isEmpty())
                .map(this::calcAverageLoad)
                .orElse(null);

        // 流列表（同时提取流数量 + 真实网络吞吐）
        JSONArray mediaList = fetchApiData(mediaServer, "getMediaList")
                .map(json -> json.getJSONArray("data"))
                .orElse(null);

        int currentStreams = mediaList != null ? mediaList.size() : 0;
        long[] networkSpeed = calcNetworkSpeed(mediaList);

        // 内存估算（getStatistic 对象数量）
        BigDecimal memoryUsage = fetchApiData(mediaServer, "getStatistic")
                .map(json -> json.getJSONObject("data"))
                .map(this::estimateMemoryUsage)
                .orElse(null);

        return VideoMediaServerMetricsResultVO.builder()
                .cpuUsage(cpuUsage)
                .memoryUsage(memoryUsage)
                .currentStreams(currentStreams)
                .networkInSpeed(networkSpeed[0])
                .networkOutSpeed(networkSpeed[1])
                .build();
    }

    /**
     * 调用 ZLM HTTP API 并提取返回数据，异常时返回 {@link Optional#empty()}。
     */
    private Optional<JSONObject> fetchApiData(VideoMediaServer entity, String apiPath) {
        try {
            MediaApiResult result = zlmRestClient.get(entity, apiPath, null);
            return Optional.ofNullable(result)
                    .filter(MediaApiResult::isSuccess)
                    .map(MediaApiResult::getData);
        } catch (Exception e) {
            log.debug("[ZLM-指标采集] {} 接口调用失败: {}", apiPath, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 计算 event poller 线程的平均负载。
     */
    private BigDecimal calcAverageLoad(JSONArray threads) {
        double totalLoad = 0;
        int count = 0;
        for (int i = 0; i < threads.size(); i++) {
            JSONObject t = threads.getJSONObject(i);
            if (t != null && t.containsKey("load")) {
                totalLoad += t.getIntValue("load");
                count++;
            }
        }
        return count > 0
                ? BigDecimal.valueOf(totalLoad / count).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
    }

    /**
     * 从 getStatistic 数据估算内存使用率。
     * <p>加权公式：Buffer≈1KB, Frame≈4KB, Packet≈1KB, MediaSource≈64KB,
     * 假定进程最大可用内存 = maxStreams*2MB（默认 500 路 ≈ 1GB），最低 512MB。</p>
     */
    private BigDecimal estimateMemoryUsage(JSONObject stat) {
        long bufferBytes = (stat.getLongValue("Buffer") + stat.getLongValue("BufferRaw")
                + stat.getLongValue("BufferList") + stat.getLongValue("BufferLikeString")) * 1024;
        long frameBytes = (stat.getLongValue("Frame") + stat.getLongValue("FrameImp")) * 4096;
        long packetBytes = (stat.getLongValue("RtpPacket") + stat.getLongValue("RtmpPacket")) * 1024;
        long sourceBytes = (stat.getLongValue("MediaSource") + stat.getLongValue("MultiMediaSourceMuxer")) * 65536;
        long estimatedBytes = bufferBytes + frameBytes + packetBytes + sourceBytes;
        // 基准：512MB
        long maxBytes = 512L * 1024 * 1024;
        double usage = (double) estimatedBytes / maxBytes * 100;
        return BigDecimal.valueOf(Math.min(usage, 100)).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 从 getMediaList 的每个流中提取 bytesSpeed，分别求和得到真实的入网/出网速率。
     * <p>ZLM getMediaList 每个流的 bytesSpeed 表示该流的实时码率（bytes/s），
     * 入网 = 所有 originType != 0（拉流/推流入）的 bytesSpeed 之和，
     * 出网 = 所有流的 readerCount * bytesSpeed 之和（每个观看者产生一份出网流量）。
     * 简化处理：入网 = 总 bytesSpeed，出网 = 总 totalReaderCount * 平均码率。</p>
     *
     * @return long[2]: [0]=networkInSpeed, [1]=networkOutSpeed
     */
    private long[] calcNetworkSpeed(JSONArray mediaList) {
        if (mediaList == null || mediaList.isEmpty()) {
            return new long[]{0L, 0L};
        }
        long totalBytesSpeed = 0;
        long totalReaderBytes = 0;
        for (int i = 0; i < mediaList.size(); i++) {
            JSONObject stream = mediaList.getJSONObject(i);
            if (stream == null) continue;
            long speed = stream.getLongValue("bytesSpeed");
            int readers = stream.getIntValue("totalReaderCount");
            totalBytesSpeed += speed;
            totalReaderBytes += speed * Math.max(readers, 1);
        }
        return new long[]{totalBytesSpeed, totalReaderBytes};
    }

    // ======================== RTP 服务器管理 ========================

    @Override
    public int createRtpServer(VideoMediaServer mediaServer, String streamId, String ssrc,
                               int port, boolean onlyAuto, boolean reUsePort, int tcpMode) {
        var params = Map.<String, Object>of(
                "port", port,
                "enable_tcp", tcpMode > 0 ? 1 : 0,
                "stream_id", streamId,
                "ssrc", ssrc,
                "only_audio", 0,
                "re_use_port", reUsePort ? 1 : 0,
                "tcp_mode", tcpMode
        );

        var result = zlmRestClient.get(mediaServer, "openRtpServer", params);
        log.info("[ZLM] openRtpServer 请求端口={}, 目标={}:{}, success={}, msg={}, data={}",
                port, mediaServer.getHost(), mediaServer.getHttpPort(),
                result.isSuccess(), result.getMsg(), result.getData());
        if (result.isSuccess() && result.getData() != null) {
            return result.getData().getIntValue("port", -1);
        }
        log.warn("创建RTP服务器失败 streamId={}, msg={}", streamId, result.getMsg());
        return -1;
    }

    @Override
    public boolean closeRtpServer(VideoMediaServer mediaServer, String streamId) {
        var params = Map.<String, Object>of("stream_id", streamId);
        var result = zlmRestClient.get(mediaServer, "closeRtpServer", params);
        if (result.isSuccess() && result.getData() != null) {
            return result.getData().getIntValue("hit", 0) > 0;
        }
        return false;
    }

    @Override
    public JSONObject listRtpServer(VideoMediaServer mediaServer) {
        var result = zlmRestClient.get(mediaServer, "listRtpServer", null);
        return result.isSuccess() ? result.getData() : null;
    }

    @Override
    public boolean updateRtpServerSsrc(VideoMediaServer mediaServer, String streamId, String ssrc) {
        var params = Map.<String, Object>of("stream_id", streamId, "ssrc", ssrc);
        var result = zlmRestClient.get(mediaServer, "updateRtpServerSSRC", params);
        return result.isSuccess();
    }

    @Override
    public boolean connectRtpServer(VideoMediaServer mediaServer, String streamId, String dstHost, int dstPort) {
        var params = Map.<String, Object>of(
                "stream_id", streamId,
                "dst_url", dstHost,
                "dst_port", dstPort
        );
        var result = zlmRestClient.get(mediaServer, "connectRtpServer", params);
        if (!result.isSuccess()) {
            log.warn("连接RTP服务器失败 streamId={}, dst={}:{}, code={}",
                    streamId, dstHost, dstPort, result.getCode());
        }
        return result.isSuccess();
    }

    // ======================== 流操作 ========================

    @Override
    public JSONObject getMediaList(VideoMediaServer mediaServer, String app, String stream) {
        var params = new HashMap<String, Object>();
        if (StrUtil.isNotBlank(app)) {
            params.put("app", app);
        }
        if (StrUtil.isNotBlank(stream)) {
            params.put("stream", stream);
        }
        params.put("schema", "rtsp");
        var result = zlmRestClient.get(mediaServer, "getMediaList", params);
        return result.isSuccess() ? result.getData() : null;
    }

    @Override
    public JSONObject getMediaInfo(VideoMediaServer mediaServer, String app, String stream, String schema) {
        var params = Map.<String, Object>of("app", app, "stream", stream, "schema", schema);
        var result = zlmRestClient.get(mediaServer, "getMediaInfo", params);
        return result.isSuccess() ? result.getData() : null;
    }

    @Override
    public boolean closeStreams(VideoMediaServer mediaServer, String app, String stream) {
        var params = new HashMap<String, Object>();
        if (StrUtil.isNotBlank(app)) {
            params.put("app", app);
        }
        if (StrUtil.isNotBlank(stream)) {
            params.put("stream", stream);
        }
        params.put("force", 1);
        var result = zlmRestClient.get(mediaServer, "close_streams", params);
        return result.isSuccess();
    }

    @Override
    public boolean isStreamReady(VideoMediaServer mediaServer, String app, String stream) {
        var result = getMediaList(mediaServer, app, stream);
        if (result == null) {
            return false;
        }
        var data = result.getJSONArray("data");
        return data != null && !data.isEmpty();
    }

    @Override
    public MediaSourceState inspectMediaSource(VideoMediaServer mediaServer,
                                               String app,
                                               String stream) {
        if (StrUtil.hasBlank(app, stream)) {
            throw new IllegalArgumentException("media source app and stream are required");
        }
        Map<String, Object> params = Map.of("app", app, "stream", stream);
        MediaApiResult result = zlmRestClient.get(mediaServer, "getMediaList", params);
        if (result == null) return MediaSourceState.UNKNOWN;
        if (result.getCode() == -500) return MediaSourceState.ABSENT;
        if (!result.isSuccess() || result.getData() == null) return MediaSourceState.UNKNOWN;
        JSONArray data = result.getData().getJSONArray("data");
        if (data == null) return MediaSourceState.UNKNOWN;
        return data.isEmpty() ? MediaSourceState.ABSENT : MediaSourceState.READY;
    }

    // ======================== RTP 推流 ========================

    @Override
    public MediaApiResult startSendRtp(VideoMediaServer mediaServer, SendRtpInfo sendRtpInfo) {
        if (sendRtpInfo.isTcpActive()) {
            return startSendRtpPassive(mediaServer, sendRtpInfo);
        }
        JSONObject params = buildSendRtpParams(sendRtpInfo);
        params.put("is_udp", sendRtpInfo.isTcp() ? 0 : 1);
        params.put("dst_url", sendRtpInfo.getHost());
        params.put("dst_port", sendRtpInfo.getPort());
        if (!sendRtpInfo.isTcp()) {
            params.put("udp_rtcp_timeout", sendRtpInfo.isRtcp() ? 1 : 0);
        }
        return zlmRestClient.post(mediaServer, "startSendRtp", params);
    }

    @Override
    public OneShotRtpStartResult startSendRtpOnce(VideoMediaServer mediaServer,
                                                  SendRtpInfo sendRtpInfo) {
        if (sendRtpInfo.isTcpActive()) {
            return zlmRestClient.postOneShot(mediaServer, "startSendRtpPassive",
                    buildSendRtpParams(sendRtpInfo));
        }
        JSONObject params = buildSendRtpParams(sendRtpInfo);
        params.put("is_udp", sendRtpInfo.isTcp() ? 0 : 1);
        params.put("dst_url", sendRtpInfo.getHost());
        params.put("dst_port", sendRtpInfo.getPort());
        if (!sendRtpInfo.isTcp()) {
            params.put("udp_rtcp_timeout", sendRtpInfo.isRtcp() ? 1 : 0);
        }
        return zlmRestClient.postOneShot(mediaServer, "startSendRtp", params);
    }

    @Override
    public MediaApiResult startSendRtpPassive(VideoMediaServer mediaServer, SendRtpInfo sendRtpInfo) {
        if (!sendRtpInfo.isTcp()) {
            throw new IllegalArgumentException("仅支持TCP被动RTP推流");
        }
        return zlmRestClient.post(mediaServer, "startSendRtpPassive", buildSendRtpParams(sendRtpInfo));
    }

    @Override
    public boolean stopSendRtp(VideoMediaServer mediaServer, SendRtpInfo sendRtpInfo) {
        if (sendRtpInfo == null
                || StrUtil.isBlank(sendRtpInfo.getApp())
                || StrUtil.isBlank(sendRtpInfo.getStream())
                || StrUtil.isBlank(sendRtpInfo.getSsrc())) {
            throw new IllegalArgumentException("停止RTP推流必须提供app、stream和ssrc");
        }
        JSONObject params = new JSONObject();
        params.put("vhost", "__defaultVhost__");
        params.put("app", sendRtpInfo.getApp());
        params.put("stream", sendRtpInfo.getStream());
        params.put("ssrc", sendRtpInfo.getSsrc());
        return zlmRestClient.post(mediaServer, "stopSendRtp", params).isSuccess();
    }

    @Override
    public OutboundSenderState inspectSendRtp(VideoMediaServer mediaServer,
                                              SendRtpInfo sendRtpInfo) {
        if (sendRtpInfo == null || StrUtil.hasBlank(
                sendRtpInfo.getApp(), sendRtpInfo.getStream(), sendRtpInfo.getSsrc())) {
            throw new IllegalArgumentException("查询RTP推流必须提供app、stream和ssrc");
        }
        JSONObject params = new JSONObject();
        params.put("vhost", "__defaultVhost__");
        params.put("app", sendRtpInfo.getApp());
        params.put("stream", sendRtpInfo.getStream());
        MediaApiResult result = zlmRestClient.get(mediaServer, "listRtpSender", params);
        if (result == null) {
            return OutboundSenderState.UNKNOWN;
        }
        if (result.getCode() == -500) {
            return OutboundSenderState.ABSENT;
        }
        if (!result.isSuccess() || result.getData() == null) {
            return OutboundSenderState.UNKNOWN;
        }
        var senders = result.getData().getJSONArray("data");
        if (senders == null) {
            return OutboundSenderState.ABSENT;
        }
        for (int index = 0; index < senders.size(); index++) {
            if (Objects.equals(sendRtpInfo.getSsrc(), senders.getString(index))) {
                return OutboundSenderState.ACTIVE;
            }
        }
        return OutboundSenderState.ABSENT;
    }

    private JSONObject buildSendRtpParams(SendRtpInfo sendRtpInfo) {
        JSONObject params = new JSONObject();
        params.put("vhost", "__defaultVhost__");
        params.put("app", sendRtpInfo.getApp());
        params.put("stream", sendRtpInfo.getStream());
        params.put("ssrc", sendRtpInfo.getSsrc());
        params.put("src_port", sendRtpInfo.getLocalPort());
        params.put("pt", sendRtpInfo.getPt());
        params.put("use_ps", sendRtpInfo.isUsePs() ? 1 : 0);
        params.put("only_audio", sendRtpInfo.isOnlyAudio() ? 1 : 0);
        return params;
    }

    @Override
    @Deprecated(since = "1.0.9")
    public MediaApiResult startSendRtp(VideoMediaServer mediaServer, JSONObject params) {
        return zlmRestClient.post(mediaServer, "startSendRtp", params);
    }

    @Override
    @Deprecated(since = "1.0.9")
    public MediaApiResult startSendRtpPassive(VideoMediaServer mediaServer, JSONObject params) {
        return zlmRestClient.post(mediaServer, "startSendRtpPassive", params);
    }

    @Override
    @Deprecated(since = "1.0.9")
    public boolean stopSendRtp(VideoMediaServer mediaServer, JSONObject params) {
        var result = zlmRestClient.post(mediaServer, "stopSendRtp", params);
        return result.isSuccess();
    }

    // ======================== 拉流代理 ========================

    @Override
    public String addStreamProxy(VideoMediaServer mediaServer, String app, String stream,
                                 String url, boolean enableAudio, boolean enableMp4, String rtpType) {
        var params = Map.<String, Object>of(
                "vhost", "__defaultVhost__",
                "app", app,
                "stream", stream,
                "url", url,
                "enable_audio", enableAudio ? 1 : 0,
                "enable_mp4", enableMp4 ? 1 : 0,
                "rtp_type", StrUtil.blankToDefault(rtpType, "0")
        );
        var result = zlmRestClient.get(mediaServer, "addStreamProxy", params);
        if (result.isSuccess() && result.getData() != null) {
            return result.getData().getString("key");
        }
        log.warn("添加拉流代理失败 app={}, stream={}, msg={}", app, stream, result.getMsg());
        return null;
    }

    @Override
    public boolean delStreamProxy(VideoMediaServer mediaServer, String streamKey) {
        var params = Map.<String, Object>of("key", streamKey);
        var result = zlmRestClient.get(mediaServer, "delStreamProxy", params);
        return result.isSuccess();
    }

    // ======================== 截图 ========================

    /**
     * ZLM 不支持「写到指定路径」这种截图语义，请改用 {@link #getSnapshotImage}。
     *
     * <p>这个签名是按 ABL 的接口设计的。ZLM 若照抄同一形状，会把 {@code getSnap} 的响应当 JSON 解析
     * （实际是 JPEG 字节，必然解析失败）而恒返回 null；就算成功，回的也是一个 ZLM 从没写过的路径。
     * 与其静默返回 null，不如当场说清楚。</p>
     */
    @Override
    public String getSnapshot(VideoMediaServer mediaServer, String app, String stream,
                              int timeoutSec, String targetPath, String fileName) {
        throw new UnsupportedOperationException(
                "ZLM 的 getSnap 内联返回图片，不写入 targetPath，请改用 getSnapshotImage");
    }

    @Override
    public Optional<byte[]> getSnapshotImage(VideoMediaServer mediaServer, String app,
                                             String stream, int timeoutSec) {
        // 让 ZLM 自己回环拉这一路流来截图：它一定连得上自己，不受对外地址与网络分区影响。
        var streamUrl = MediaUrlUtils.buildStreamUrl("rtsp", "127.0.0.1",
                mediaServer.getRtspPort(), app + "/" + stream);
        var params = Map.<String, Object>of(
                "url", streamUrl,
                "timeout_sec", timeoutSec,
                // 不让 ZLM 缓存截图：调用方要的是「此刻」的画面。
                "expire_sec", 1
        );
        return zlmRestClient.getBinary(mediaServer, "getSnap", params);
    }

    // ======================== 回放控制 ========================

    @Override
    public boolean setPlaybackSpeed(VideoMediaServer mediaServer, String app, String stream, float speed) {
        var params = Map.<String, Object>of(
                "app", app,
                "stream", stream,
                "speed", speed,
                "schema", "rtsp"
        );
        var result = zlmRestClient.get(mediaServer, "setRecordSpeed", params);
        return result.isSuccess();
    }

    @Override
    public boolean seekPlayback(VideoMediaServer mediaServer, String app, String stream, long stampSeconds) {
        var params = Map.<String, Object>of(
                "app", app,
                "stream", stream,
                "stamp", stampSeconds * 1000,
                "schema", "rtsp"
        );
        var result = zlmRestClient.get(mediaServer, "seekRecordStamp", params);
        return result.isSuccess();
    }

    // ======================== RTP 健康检查 ========================

    @Override
    public boolean pauseRtpCheck(VideoMediaServer mediaServer, String streamId) {
        var params = Map.<String, Object>of("stream_id", streamId);
        var result = zlmRestClient.get(mediaServer, "pauseRtpCheck", params);
        return result.isSuccess();
    }

    @Override
    public boolean resumeRtpCheck(VideoMediaServer mediaServer, String streamId) {
        var params = Map.<String, Object>of("stream_id", streamId);
        var result = zlmRestClient.get(mediaServer, "resumeRtpCheck", params);
        return result.isSuccess();
    }

    // ======================== 录像管理 ========================

    @Override
    public boolean loadMp4File(VideoMediaServer mediaServer, String app, String stream, String filePath) {
        var params = Map.<String, Object>of(
                "vhost", "__defaultVhost__",
                "app", app,
                "stream", stream,
                "file_path", filePath
        );
        var result = zlmRestClient.get(mediaServer, "loadMP4File", params);
        return result.isSuccess();
    }

    /**
     * 查询录像文件列表。
     * <p>调用的是查询接口，不能误用 {@code deleteRecordDirectory}：后者会删除整个录像目录。
     * <p>ZLM 的 {@code period} 只接受单个日期，跨天查询由调用方按天多次调用。
     * 传了跨天区间时取起始日期，并留一行日志说明只查了这一天。
     */
    @Override
    public JSONObject queryRecordList(VideoMediaServer mediaServer, String app, String stream,
                                      String startTime, String endTime) {
        var params = new java.util.HashMap<String, Object>();
        params.put("vhost", "__defaultVhost__");
        params.put("app", app);
        params.put("stream", stream);
        String period = toRecordPeriod(startTime);
        if (StrUtil.isNotBlank(period)) {
            params.put("period", period);
            String endPeriod = toRecordPeriod(endTime);
            if (StrUtil.isNotBlank(endPeriod) && !period.equals(endPeriod)) {
                log.info("[ZLM录像查询] 只支持按单日查询，本次按起始日期查: app={}, stream={}, period={}, 请求区间={}~{}",
                        app, stream, period, startTime, endTime);
            }
        }
        var result = zlmRestClient.get(mediaServer, "getMp4RecordFile", params);
        return result.isSuccess() ? result.getData() : null;
    }

    /** 取日期部分作为 ZLM 的 period；解析不出来返回 null，由调用方决定退化为全量查询。 */
    private String toRecordPeriod(String time) {
        if (StrUtil.isBlank(time)) {
            return null;
        }
        String trimmed = time.trim();
        return trimmed.length() >= 10 ? trimmed.substring(0, 10) : null;
    }

    @Override
    public boolean deleteRecordFile(VideoMediaServer mediaServer, String app, String stream, String period) {
        if (StrUtil.hasBlank(app, stream, period)) {
            log.warn("[ZLM录像删除] 入参不全，跳过: app={}, stream={}, period={}", app, stream, period);
            return false;
        }
        var params = Map.<String, Object>of(
                "vhost", "__defaultVhost__",
                "app", app,
                "stream", stream,
                "period", period
        );
        var result = zlmRestClient.get(mediaServer, "deleteRecordDirectory", params);
        if (!result.isSuccess()) {
            log.warn("[ZLM录像删除] 节点未确认删除: app={}, stream={}, period={}", app, stream, period);
            return false;
        }
        return true;
    }

    // ======================== 构建流地址 ========================

    @Override
    public JSONObject buildStreamUrls(VideoMediaServer mediaServer, String app, String stream) {
        var urls = new JSONObject();
        var host = StrUtil.blankToDefault(mediaServer.getStreamHost(), mediaServer.getHost());
        String flvPath = app + "/" + stream + ".live.flv";
        String hlsPath = app + "/" + stream + "/hls.m3u8";
        String streamPath = app + "/" + stream;

        // RTSP
        urls.put("rtsp", MediaUrlUtils.buildStreamUrl("rtsp", host, mediaServer.getRtspPort(), streamPath));
        // RTMP
        urls.put("rtmp", MediaUrlUtils.buildStreamUrl("rtmp", host, mediaServer.getRtmpPort(), streamPath));
        // HTTP-FLV
        urls.put("flv", MediaUrlUtils.buildStreamUrl("http", host, mediaServer.getHttpPort(), flvPath));
        // WS-FLV
        urls.put("ws_flv", MediaUrlUtils.buildStreamUrl("ws", host, mediaServer.getHttpPort(), flvPath));
        // HLS
        urls.put("hls", MediaUrlUtils.buildStreamUrl("http", host, mediaServer.getHttpPort(), hlsPath));
        // FMP4
        urls.put("fmp4", MediaUrlUtils.buildStreamUrl("http", host, mediaServer.getHttpPort(), app + "/" + stream + ".live.mp4"));
        // TS
        urls.put("ts", MediaUrlUtils.buildStreamUrl("http", host, mediaServer.getHttpPort(), app + "/" + stream + ".live.ts"));

        // SSL 变体
        if (mediaServer.getHttpSslPort() != null && mediaServer.getHttpSslPort() > 0) {
            urls.put("flv_https", MediaUrlUtils.buildStreamUrl("https", host, mediaServer.getHttpSslPort(), flvPath));
            urls.put("hls_https", MediaUrlUtils.buildStreamUrl("https", host, mediaServer.getHttpSslPort(), hlsPath));
            urls.put("wss_flv", MediaUrlUtils.buildStreamUrl("wss", host, mediaServer.getHttpSslPort(), flvPath));
        }
        if (mediaServer.getRtspSslPort() != null && mediaServer.getRtspSslPort() > 0) {
            urls.put("rtsps", MediaUrlUtils.buildStreamUrl("rtsps", host, mediaServer.getRtspSslPort(), streamPath));
        }

        return urls;
    }
}
