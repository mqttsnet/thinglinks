package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Description:
 * 订阅命令发送器。
 * 负责构建和发送 GB/T 28181 订阅类 SIP SUBSCRIBE 命令，包括：
 * - 目录订阅（Catalog）
 * - 告警订阅（Alarm）
 * - 移动位置订阅（MobilePosition）
 * <p>
 * 支持订阅和取消订阅（expires=0）。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubscribeCommander {

    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final GbProtocolAdapterFactory gbProtocolAdapterFactory;
    private final SipCommandEventPublisher sipCommandEventPublisher;

    /**
     * SN 序列号生成器
     */
    private final AtomicInteger snGenerator = new AtomicInteger(1);

    /**
     * 默认订阅有效期（秒）
     */
    private static final int DEFAULT_SUBSCRIBE_EXPIRES = 3600;

    /**
     * 发送目录订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     * @param expires    订阅有效期（秒，0 表示取消订阅）
     */
    public void catalogSubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolVersionEnum gbVersion,
                                 int expires) {
        catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires);
    }

    public void catalogSubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolAdapter adapter,
                                 int expires) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildCatalogSubscribeXml(sn, deviceIdentification);
        sendSubscribe(deviceIdentification, deviceIp, devicePort, transport, xml,
                expires, "Catalog", "CATALOG_SUBSCRIBE", adapter.getEncoding());
    }

    /**
     * 发起或续订目录订阅，并返回设备的 SIP 应答。
     *
     * @param dialog {@code null} 表示首次订阅；非空时复用 Dialog 并递增 CSeq
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> catalogSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolVersionEnum gbVersion, int expires,
            DeviceSubscribeDialog dialog) {
        return catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires, dialog);
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> catalogSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolAdapter adapter, int expires,
            DeviceSubscribeDialog dialog) {
        return subscribe(deviceIdentification, deviceIp, devicePort, transport, adapter,
                DeviceSubscribeEventType.CATALOG, 0, expires, dialog);
    }

    /**
     * 发送目录订阅（使用默认有效期）
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void catalogSubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolVersionEnum gbVersion) {
        catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    public void catalogSubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolAdapter adapter) {
        catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    /**
     * 取消目录订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void catalogUnsubscribe(String deviceIdentification,
                                   String deviceIp, int devicePort,
                                   String transport,
                                   GbProtocolVersionEnum gbVersion) {
        catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, 0);
    }

    public void catalogUnsubscribe(String deviceIdentification,
                                   String deviceIp, int devicePort,
                                   String transport,
                                   GbProtocolAdapter adapter) {
        catalogSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, 0);
    }

    /**
     * 发送告警订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     * @param expires    订阅有效期（秒，0 表示取消订阅）
     */
    public void alarmSubscribe(String deviceIdentification,
                               String deviceIp, int devicePort,
                               String transport,
                               GbProtocolVersionEnum gbVersion,
                               int expires) {
        alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires);
    }

    public void alarmSubscribe(String deviceIdentification,
                               String deviceIp, int devicePort,
                               String transport,
                               GbProtocolAdapter adapter,
                               int expires) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildAlarmSubscribeXml(sn, deviceIdentification);
        sendSubscribe(deviceIdentification, deviceIp, devicePort, transport, xml,
                expires, "Alarm", "ALARM_SUBSCRIBE", adapter.getEncoding());
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> alarmSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolVersionEnum gbVersion, int expires,
            DeviceSubscribeDialog dialog) {
        return alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires, dialog);
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> alarmSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolAdapter adapter, int expires,
            DeviceSubscribeDialog dialog) {
        return subscribe(deviceIdentification, deviceIp, devicePort, transport, adapter,
                DeviceSubscribeEventType.ALARM, 0, expires, dialog);
    }

    /**
     * 发送告警订阅（使用默认有效期）
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void alarmSubscribe(String deviceIdentification,
                               String deviceIp, int devicePort,
                               String transport,
                               GbProtocolVersionEnum gbVersion) {
        alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    public void alarmSubscribe(String deviceIdentification,
                               String deviceIp, int devicePort,
                               String transport,
                               GbProtocolAdapter adapter) {
        alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    /**
     * 取消告警订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     */
    public void alarmUnsubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolVersionEnum gbVersion) {
        alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, 0);
    }

    public void alarmUnsubscribe(String deviceIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 GbProtocolAdapter adapter) {
        alarmSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, 0);
    }

    /**
     * 发送移动位置订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     * @param interval   位置上报间隔（秒）
     * @param expires    订阅有效期（秒，0 表示取消订阅）
     */
    public void mobilePositionSubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolVersionEnum gbVersion,
                                        int interval, int expires) {
        mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), interval, expires);
    }

    public void mobilePositionSubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolAdapter adapter,
                                        int interval, int expires) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildMobilePositionSubscribeXml(sn, deviceIdentification, interval);
        sendSubscribe(deviceIdentification, deviceIp, devicePort, transport, xml,
                expires, "presence", "MOBILE_POSITION_SUBSCRIBE", adapter.getEncoding());
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> mobilePositionSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolVersionEnum gbVersion,
            int interval, int expires, DeviceSubscribeDialog dialog) {
        return mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), interval, expires, dialog);
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> mobilePositionSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolAdapter adapter,
            int interval, int expires, DeviceSubscribeDialog dialog) {
        return subscribe(deviceIdentification, deviceIp, devicePort, transport, adapter,
                DeviceSubscribeEventType.MOBILE_POSITION, interval, expires, dialog);
    }

    /**
     * 发送移动位置订阅（使用默认有效期）
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本
     * @param interval   位置上报间隔（秒）
     */
    public void mobilePositionSubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolVersionEnum gbVersion,
                                        int interval) {
        mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbVersion, interval, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    public void mobilePositionSubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolAdapter adapter,
                                        int interval) {
        mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                adapter, interval, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    /**
     * 取消移动位置订阅
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     */
    public void mobilePositionUnsubscribe(String deviceIdentification,
                                          String deviceIp, int devicePort,
                                          String transport,
                                          GbProtocolVersionEnum gbVersion) {
        mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, 0, 0);
    }

    public void mobilePositionUnsubscribe(String deviceIdentification,
                                          String deviceIp, int devicePort,
                                          String transport,
                                          GbProtocolAdapter adapter) {
        mobilePositionSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, 0, 0);
    }

    /**
     * 发送录像状态订阅（GB2022 新增）。
     * 订阅设备的录像状态变更事件，当设备开始/停止录像时收到 NOTIFY 通知。
     * 仅 GB2022 设备支持此订阅类型，GB2016 设备调用时会发送空 XML（无效果）。
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     * @param expires    订阅有效期（秒，0 表示取消订阅）
     */
    public void recordStatusSubscribe(String deviceIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolVersionEnum gbVersion,
                                      int expires) {
        recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires);
    }

    public void recordStatusSubscribe(String deviceIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolAdapter adapter,
                                      int expires) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = adapter.buildRecordStatusSubscribeXml(sn, deviceIdentification);
        if (xml == null || xml.isBlank()) {
            log.warn("当前协议版本({})不支持录像状态订阅，跳过: deviceIdentification={}",
                    adapter.getVersion(), deviceIdentification);
            return;
        }
        sendSubscribe(deviceIdentification, deviceIp, devicePort, transport, xml,
                expires, "RecordStatus", "RECORD_STATUS_SUBSCRIBE", adapter.getEncoding());
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> recordStatusSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolVersionEnum gbVersion, int expires,
            DeviceSubscribeDialog dialog) {
        return recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion), expires, dialog);
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> recordStatusSubscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolAdapter adapter, int expires,
            DeviceSubscribeDialog dialog) {
        return subscribe(deviceIdentification, deviceIp, devicePort, transport, adapter,
                DeviceSubscribeEventType.RECORD_STATUS, 0, expires, dialog);
    }

    /**
     * 发送录像状态订阅（使用默认有效期，GB2022 新增）
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     */
    public void recordStatusSubscribe(String deviceIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolVersionEnum gbVersion) {
        recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    public void recordStatusSubscribe(String deviceIdentification,
                                      String deviceIp, int devicePort,
                                      String transport,
                                      GbProtocolAdapter adapter) {
        recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport,
                adapter, DEFAULT_SUBSCRIBE_EXPIRES);
    }

    /**
     * 取消录像状态订阅（GB2022 新增）
     *
     * @param deviceIdentification   设备国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param gbVersion  协议版本 {@link GbProtocolVersionEnum}
     */
    public void recordStatusUnsubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolVersionEnum gbVersion) {
        recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport, gbVersion, 0);
    }

    public void recordStatusUnsubscribe(String deviceIdentification,
                                        String deviceIp, int devicePort,
                                        String transport,
                                        GbProtocolAdapter adapter) {
        recordStatusSubscribe(deviceIdentification, deviceIp, devicePort, transport, adapter, 0);
    }

    /**
     * 通用的 Dialog-aware SUBSCRIBE 入口。
     *
     * <p>逻辑事件使用 {@link DeviceSubscribeEventType}，SIP Event Header 的协议值在本类
     * 私有映射中确定，避免把 {@code presence} 泄漏进缓存键与业务状态。</p>
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> subscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolVersionEnum gbVersion,
            DeviceSubscribeEventType eventType, int interval, int expires,
            DeviceSubscribeDialog dialog) {
        return subscribe(deviceIdentification, deviceIp, devicePort, transport,
                gbProtocolAdapterFactory.getAdapterOrDefault(gbVersion),
                eventType, interval, expires, dialog);
    }

    public CompletableFuture<SipSubscribe.EventResult<?>> subscribe(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, GbProtocolAdapter adapter,
            DeviceSubscribeEventType eventType, int interval, int expires,
            DeviceSubscribeDialog dialog) {
        String sn = String.valueOf(snGenerator.getAndIncrement());
        String xml = buildSubscribeXml(adapter, eventType, sn, deviceIdentification, interval);
        if (xml == null || xml.isBlank()) {
            String message = "当前协议版本(" + adapter.getVersion() + ")不支持"
                    + eventType.getLogicalValue() + "订阅: deviceIdentification=" + deviceIdentification;
            log.warn(message);
            return CompletableFuture.failedFuture(BizException.wrap(message));
        }
        return sendSubscribeAsync(deviceIdentification, deviceIp, devicePort, transport, xml,
                expires, eventType, adapter.getEncoding(), dialog);
    }

    private String buildSubscribeXml(GbProtocolAdapter adapter,
                                     DeviceSubscribeEventType eventType,
                                     String sn, String deviceIdentification,
                                     int interval) {
        return switch (eventType) {
            case CATALOG -> adapter.buildCatalogSubscribeXml(sn, deviceIdentification);
            case ALARM -> adapter.buildAlarmSubscribeXml(sn, deviceIdentification);
            case MOBILE_POSITION -> adapter.buildMobilePositionSubscribeXml(sn, deviceIdentification, interval);
            case RECORD_STATUS -> adapter.buildRecordStatusSubscribeXml(sn, deviceIdentification);
        };
    }

    private String sipEventType(DeviceSubscribeEventType eventType) {
        return switch (eventType) {
            case CATALOG -> "Catalog";
            case ALARM -> "Alarm";
            case MOBILE_POSITION -> "presence";
            case RECORD_STATUS -> "RecordStatus";
        };
    }

    private String commandType(DeviceSubscribeEventType eventType) {
        return switch (eventType) {
            case CATALOG -> "CATALOG_SUBSCRIBE";
            case ALARM -> "ALARM_SUBSCRIBE";
            case MOBILE_POSITION -> "MOBILE_POSITION_SUBSCRIBE";
            case RECORD_STATUS -> "RECORD_STATUS_SUBSCRIBE";
        };
    }

    private CompletableFuture<SipSubscribe.EventResult<?>> sendSubscribeAsync(
            String deviceIdentification, String deviceIp, int devicePort,
            String transport, String xmlContent, int expires,
            DeviceSubscribeEventType eventType, String charset,
            DeviceSubscribeDialog dialog) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            CallIdHeader callId;
            String fromTag;
            long cseq;
            String toTag;
            if (dialog == null) {
                callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
                fromTag = null;
                cseq = 1L;
                toTag = null;
            } else {
                validateDialog(deviceIdentification, eventType, dialog);
                callId = SipFactory.getInstance().createHeaderFactory()
                        .createCallIdHeader(dialog.getCallId());
                fromTag = dialog.getFromTag();
                cseq = Math.incrementExact(dialog.getCseq());
                toTag = dialog.getToTag();
            }

            Request request = sipMessageBuilder.buildSubscribeRequest(
                    deviceIdentification, deviceIp, devicePort, transport,
                    xmlContent, callId, expires, sipEventType(eventType), tenantConfig,
                    fromTag, cseq, toTag, charset);
            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(tenantConfig.getEffectiveHost(), request, null);

            String action = expires > 0 ? "订阅" : "取消订阅";
            log.info("发送{}({}，异步): deviceIdentification={}, expires={}, callId={}, cseq={}",
                    commandType(eventType), action, deviceIdentification, expires, callId.getCallId(), cseq);
            publishSentEvent(commandType(eventType), deviceIdentification, callId.getCallId());
            return future;
        } catch (Exception e) {
            log.error("发送{}失败: deviceIdentification={}", commandType(eventType), deviceIdentification, e);
            throw BizException.wrap("发送" + commandType(eventType) + "失败: " + e.getMessage());
        }
    }

    private void validateDialog(String deviceIdentification,
                                DeviceSubscribeEventType eventType,
                                DeviceSubscribeDialog dialog) {
        if (!deviceIdentification.equals(dialog.getDeviceIdentification())) {
            throw new IllegalArgumentException("订阅 Dialog 设备编号不匹配");
        }
        if (!eventType.getLogicalValue().equals(dialog.getEventType())) {
            throw new IllegalArgumentException("订阅 Dialog 事件类型不匹配");
        }
        if (dialog.getCallId() == null || dialog.getCallId().isBlank()) {
            throw new IllegalArgumentException("订阅 Dialog 缺少 Call-ID");
        }
        if (dialog.getFromTag() == null || dialog.getFromTag().isBlank()) {
            throw new IllegalArgumentException("订阅 Dialog 缺少 From-tag");
        }
    }

    private void publishSentEvent(String commandType,
                                  String deviceIdentification,
                                  String callId) {
        try {
            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType(commandType)
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(null)
                            .callId(callId)
                            .sipMethod("SUBSCRIBE")
                            .build());
        } catch (Exception e) {
            // SIP 请求已经发出且响应 Future 已注册。观察事件失败不能改变主结果，
            // 否则调用方会丢弃 Future 并重试，造成重复订阅或重复退订。
            log.warn("发布 SIP 命令已发送事件失败，忽略观察侧异常: commandType={}, deviceIdentification={}, callId={}",
                    commandType, deviceIdentification, callId, e);
        }
    }

    /**
     * 通用订阅命令发送
     */
    private void sendSubscribe(String deviceIdentification,
                               String deviceIp, int devicePort,
                               String transport, String xmlContent,
                               int expires, String eventType,
                               String subscribeType, String charset) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            CallIdHeader callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            Request request = sipMessageBuilder.buildSubscribeRequest(
                    deviceIdentification, deviceIp, devicePort, transport,
                    xmlContent, callId, expires, eventType, tenantConfig, charset);

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            String action = expires > 0 ? "订阅" : "取消订阅";
            log.info("发送{}({}): deviceIdentification={}, expires={}, callId={}",
                    subscribeType, action, deviceIdentification, expires, callId.getCallId());

            publishSentEvent(subscribeType, deviceIdentification, callId.getCallId());
        } catch (Exception e) {
            log.error("发送{}失败: deviceIdentification={}", subscribeType, deviceIdentification, e);
            throw BizException.wrap("发送" + subscribeType + "失败: " + e.getMessage());
        }
    }
}
