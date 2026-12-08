package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Description:
 * 设备查询命令发送器。
 * 负责构建和发送 GB/T 28181 查询类 SIP MESSAGE 命令，包括：
 * - 设备目录查询（Catalog）
 * - 设备信息查询（DeviceInfo）
 * - 设备状态查询（DeviceStatus）
 * - 设备录像查询（RecordInfo）
 * - 预置位查询（PresetQuery）
 * <p>
 * 所有查询通过 GbProtocolAdapter 适配不同协议版本的 XML 差异。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueryCommander {

    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final GbProtocolAdapterFactory gbProtocolAdapterFactory;
    private final SipCommandEventPublisher sipCommandEventPublisher;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;
    private final CatalogSyncManager catalogSyncManager;

    /**
     * SN 序列号生成器
     */
    private final AtomicInteger snGenerator = new AtomicInteger(1);

    /**
     * 发送设备目录查询
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void catalogQuery(String deviceIdentification,
                             String deviceIp, int devicePort,
                             String transport,
                             GbProtocolVersionEnum gbVersion) {
        catalogQuery(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion));
    }

    public void catalogQuery(String deviceIdentification,
                             String deviceIp, int devicePort,
                             String transport,
                             GbProtocolAdapter adapter) {
        catalogSyncManager.withNewGeneration(deviceIdentification, generation -> {
            String xml = adapter.buildCatalogQueryXml(generation.sn(), deviceIdentification);
            sendQuery(deviceIdentification, deviceIp, devicePort, transport,
                    xml, "CATALOG", adapter.getEncoding());
            return null;
        });
    }

    /**
     * 发送设备信息查询
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void deviceInfoQuery(String deviceIdentification,
                                String deviceIp, int devicePort,
                                String transport,
                                GbProtocolVersionEnum gbVersion) {
        deviceInfoQuery(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion));
    }

    public void deviceInfoQuery(String deviceIdentification,
                                String deviceIp, int devicePort,
                                String transport,
                                GbProtocolAdapter adapter) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildDeviceInfoQueryXml(sn, deviceIdentification);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml, "DEVICE_INFO", adapter.getEncoding());
    }

    /**
     * 发送设备状态查询
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void deviceStatusQuery(String deviceIdentification,
                                  String deviceIp, int devicePort,
                                  String transport,
                                  GbProtocolVersionEnum gbVersion) {
        deviceStatusQuery(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion));
    }

    public void deviceStatusQuery(String deviceIdentification,
                                  String deviceIp, int devicePort,
                                  String transport,
                                  GbProtocolAdapter adapter) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildDeviceStatusQueryXml(sn, deviceIdentification);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml, "DEVICE_STATUS", adapter.getEncoding());
    }

    /**
     * 发送设备录像查询
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     * @param startTime  查询开始时间（ISO 格式，如 2026-03-30T00:00:00）
     * @param endTime    查询结束时间
     */
    public void recordInfoQuery(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport,
                                GbProtocolVersionEnum gbVersion,
                                String startTime, String endTime) {
        recordInfoQuery(deviceIdentification, channelIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), startTime, endTime);
    }

    public void recordInfoQuery(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport,
                                GbProtocolAdapter adapter,
                                String startTime, String endTime) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildRecordInfoQueryXml(sn, deviceIdentification, channelIdentification, startTime, endTime);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml, "RECORD_INFO", adapter.getEncoding());
    }

    /**
     * Sends a cascade RecordInfo query with the persisted downstream SN and request SIP snapshot.
     * Build/configuration failures are definitely pre-send. Once {@code transmitRequest} is
     * entered, any exception is outcome-unknown and the durable mapping must be retained.
     */
    public RecordInfoQueryTransmitResult recordInfoQueryExplicit(
            String deviceIdentification, String channelIdentification,
            String deviceIp, int devicePort, String transport,
            GbProtocolAdapter adapter, TenantSipConfig tenantConfig,
            String sn, String startTime, String endTime,
            int secrecy, String recordType) {
        Request request;
        CallIdHeader callId;
        String localHost;
        try {
            if (adapter == null || tenantConfig == null) {
                throw new IllegalArgumentException("RecordInfo query configuration is unavailable");
            }
            localHost = tenantConfig.getEffectiveHost();
            String xml = adapter.buildRecordInfoQueryXml(sn, deviceIdentification,
                    channelIdentification, startTime, endTime, secrecy, recordType);
            callId = sipSender.getNewCallIdHeader(localHost, transport);
            if (callId == null) throw new IllegalStateException("RecordInfo Call-ID is unavailable");
            request = sipMessageBuilder.buildMessageRequest(
                    deviceIdentification, deviceIp, devicePort, transport,
                    xml, callId, tenantConfig, adapter.getEncoding());
        } catch (Exception definitelyNotSent) {
            log.warn("RecordInfo级联查询发送前失败: deviceIdentification={}, error={}",
                    deviceIdentification,
                    SensitiveLogSanitizer.sanitize(definitelyNotSent.getMessage()));
            return new RecordInfoQueryTransmitResult(
                    RecordInfoQueryTransmitOutcome.DEFINITELY_NOT_SENT, null);
        }
        try {
            sipSender.transmitRequest(localHost, request);
        } catch (Exception unknown) {
            log.warn("RecordInfo级联查询发送结果不确定: deviceIdentification={}, callId={}, error={}",
                    deviceIdentification, callId.getCallId(),
                    SensitiveLogSanitizer.sanitize(unknown.getMessage()));
            return new RecordInfoQueryTransmitResult(
                    RecordInfoQueryTransmitOutcome.UNKNOWN, callId.getCallId());
        }
        try {
            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("RECORD_INFO")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("MESSAGE")
                            .build());
        } catch (RuntimeException eventFailure) {
            // The SIP MESSAGE was already accepted by the sender; observability must not trigger
            // mapping compensation or a second downstream query.
            log.warn("RecordInfo级联查询事件发布失败: deviceIdentification={}, callId={}, error={}",
                    deviceIdentification, callId.getCallId(),
                    SensitiveLogSanitizer.sanitize(eventFailure.getMessage()));
        }
        return new RecordInfoQueryTransmitResult(
                RecordInfoQueryTransmitOutcome.SENT, callId.getCallId());
    }

    public enum RecordInfoQueryTransmitOutcome {
        SENT, DEFINITELY_NOT_SENT, UNKNOWN
    }

    public record RecordInfoQueryTransmitResult(
            RecordInfoQueryTransmitOutcome outcome, String callId) {
    }

    /**
     * 发送预置位查询。
     * <p>返回本次使用的 SN，调用方要靠它把异步应答对上号——应答与请求之间除了 SN 没有别的关联。
     * 因此必须<b>先订阅再发送</b>：设备回得比订阅快的话，应答会被当成没人等而丢掉。
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param sn         本次查询的 SN，由调用方生成并用于订阅
     */
    public void presetQuery(String deviceIdentification, String channelIdentification,
                            String deviceIp, int devicePort,
                            String transport, String sn) {
        String xml = """
                <?xml version="1.0" encoding="GB2312"?>
                <Query>
                <CmdType>PresetQuery</CmdType>
                <SN>%s</SN>
                <DeviceID>%s</DeviceID>
                </Query>""".formatted(sn, channelIdentification);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml, "PRESET_QUERY");
    }

    /**
     * 取下一个查询 SN，供调用方在发送前先建立订阅。
     *
     * @return 递增的查询序号
     */
    public String nextQuerySn() {
        return String.valueOf(snGenerator.getAndIncrement());
    }

    /**
     * 发送带录像类型过滤的录像查询（GB2022 增强）。
     * 允许按录像类型（定时/报警/手动）过滤查询结果。
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     * @param startTime  查询开始时间（ISO 8601 格式）
     * @param endTime    查询结束时间
     * @param recordType 录像类型（time/alarm/manual/all）
     */
    public void recordInfoQueryByType(String deviceIdentification, String channelIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolVersionEnum gbVersion,
                                      String startTime, String endTime,
                                      String recordType) {
        recordInfoQueryByType(deviceIdentification, channelIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), startTime, endTime, recordType);
    }

    public void recordInfoQueryByType(String deviceIdentification, String channelIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolAdapter adapter,
                                      String startTime, String endTime,
                                      String recordType) {
        recordInfoQueryByType(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, adapter, nextQuerySn(), startTime, endTime, recordType);
    }

    /**
     * 发送带调用方指定 SN 的录像查询。
     *
     * <p>同步录像列表必须在发送前按 SN 登记等待器；不能让本方法内部生成一个调用方
     * 看不见的序号，否则设备的异步分包无法和当前请求关联。</p>
     */
    public void recordInfoQueryByType(String deviceIdentification, String channelIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolAdapter adapter,
                                      String sn, String startTime, String endTime,
                                      String recordType) {
        if (sn == null || sn.isBlank()) {
            throw new IllegalArgumentException("record info SN must not be blank");
        }
        String xml = adapter.buildRecordInfoQueryXml(sn, deviceIdentification, channelIdentification, startTime, endTime, recordType);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml,
                "RECORD_INFO_BY_TYPE", adapter.getEncoding());
    }

    /**
     * 发送 BusinessGroup 业务分组目录查询（GB2022 新增）。
     * 仅查询属于指定业务分组下的通道列表。
     *
     * @param deviceIdentification        设备国标编号
     * @param deviceIp        设备 IP
     * @param devicePort      设备 SIP 端口
     * @param transport       传输协议
     * @param gbVersion       协议版本 {@link GbProtocolVersionEnum}
     * @param businessGroupId 业务分组编号
     */
    public void businessGroupCatalogQuery(String deviceIdentification,
                                          String deviceIp, int devicePort,
                                          String transport,
                                          GbProtocolVersionEnum gbVersion,
                                          String businessGroupId) {
        businessGroupCatalogQuery(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), businessGroupId);
    }

    public void businessGroupCatalogQuery(String deviceIdentification,
                                          String deviceIp, int devicePort,
                                          String transport,
                                          GbProtocolAdapter adapter,
                                          String businessGroupId) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildBusinessGroupCatalogQueryXml(sn, deviceIdentification, businessGroupId);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml,
                "BUSINESS_GROUP_CATALOG", adapter.getEncoding());
    }

    /**
     * 发送配置下载查询。
     * 通过 {@link GbProtocolAdapter} 构建版本适配的配置下载 XML。
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     * @param configType 配置类型（BasicParam/VideoParamOpt/SVACEncodeConfig/SVACDecodeConfig）
     */
    public void configDownloadQuery(String deviceIdentification, String channelIdentification,
                                    String deviceIp, int devicePort,
                                    String transport,
                                    GbProtocolVersionEnum gbVersion,
                                    String configType) {
        configDownloadQuery(deviceIdentification, channelIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), configType);
    }

    public void configDownloadQuery(String deviceIdentification, String channelIdentification,
                                    String deviceIp, int devicePort,
                                    String transport,
                                    GbProtocolAdapter adapter,
                                    String configType) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildConfigDownloadXml(sn, channelIdentification, configType);
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xml,
                "CONFIG_DOWNLOAD", adapter.getEncoding());
    }

    /**
     * 发送配置下载查询（向后兼容，不指定协议版本，使用 GB2016 默认）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param configType 配置类型（BasicParam/VideoParamOpt 等）
     */
    public void configDownloadQuery(String deviceIdentification, String channelIdentification,
                                    String deviceIp, int devicePort,
                                    String transport, String configType) {
        configDownloadQuery(deviceIdentification, channelIdentification, deviceIp, devicePort, transport,
                gbProtocolVersionResolver.resolveAdapter(null), configType);
    }

    /**
     * 通用查询命令发送
     */
    private void sendQuery(String deviceIdentification,
                           String deviceIp, int devicePort,
                           String transport, String xmlContent,
                           String queryType) {
        sendQuery(deviceIdentification, deviceIp, devicePort, transport, xmlContent, queryType, null);
    }

    private void sendQuery(String deviceIdentification,
                           String deviceIp, int devicePort,
                           String transport, String xmlContent,
                           String queryType, String charset) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            CallIdHeader callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            Request request = charset == null
                    ? sipMessageBuilder.buildMessageRequest(
                            deviceIdentification, deviceIp, devicePort, transport, xmlContent, callId, tenantConfig)
                    : sipMessageBuilder.buildMessageRequest(
                            deviceIdentification, deviceIp, devicePort, transport, xmlContent, callId, tenantConfig,
                            charset);

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            log.info("发送{}查询: deviceIdentification={}, callId={}", queryType, deviceIdentification, callId.getCallId());

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType(queryType)
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(null)
                            .callId(callId.getCallId())
                            .sipMethod("MESSAGE")
                            .build());
        } catch (Exception e) {
            log.error("发送{}查询失败: deviceIdentification={}", queryType, deviceIdentification, e);
            throw BizException.wrap("发送" + queryType + "查询失败: " + e.getMessage());
        }
    }
}
