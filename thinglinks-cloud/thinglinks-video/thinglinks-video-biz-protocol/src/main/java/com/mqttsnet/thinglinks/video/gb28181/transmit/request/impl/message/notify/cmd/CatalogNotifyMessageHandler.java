package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.CatalogChannelParser;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.NotifyMessageHandler;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.util.Collections;
import java.util.Iterator;
import java.util.Locale;

/**
 * 目录增量变更通知处理器。
 *
 * <p>MESSAGE 根 {@code Notify} 与 SIP NOTIFY 都复用同一个根路由并进入本处理器。
 * 整批 DeviceList 在 Catalog 设备 guard 内串行执行，但不会创建/接受全量轮次、写 Hash、
 * 更新全量计数或执行全量收尾。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class CatalogNotifyMessageHandler extends SIPRequestProcessorParent implements InitializingBean, IMessageHandler {

    private static final String ROOT_NOTIFY = "Notify";
    private final String cmdType = CmdTypeEnum.CATALOG.getValue();

    @Autowired
    private NotifyMessageHandler notifyMessageHandler;

    @Autowired
    private VideoChannelService videoChannelService;

    @Autowired
    private CatalogSyncManager catalogSyncManager;

    @Override
    public void afterPropertiesSet() {
        notifyMessageHandler.addHandler(cmdType, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        if (deviceInfo == null) {
            log.warn("[CatalogNotify] 设备信息为空，忽略目录变更通知");
            return;
        }
        acknowledge(evt, deviceInfo.getDeviceIdentification());

        String deviceIdentification = deviceInfo.getDeviceIdentification();
        String rootName = element == null ? null : element.getName();
        String receivedCmdType = element == null ? null : XmlUtil.getText(element, "CmdType");
        if (StrUtil.isBlank(deviceIdentification)
                || !ROOT_NOTIFY.equals(rootName)
                || !cmdType.equals(receivedCmdType)) {
            log.warn("[CatalogNotify] 拒绝错误根节点或CmdType: device={}, root={}, cmdType={}",
                    deviceIdentification, rootName, receivedCmdType);
            return;
        }

        Element deviceList = element.element("DeviceList");
        if (deviceList == null) {
            log.warn("[CatalogNotify] 设备: {}, DeviceList为空", deviceIdentification);
            return;
        }

        try {
            catalogSyncManager.withDeviceGuard(deviceIdentification, () -> {
                Iterator<Element> items = deviceList.elementIterator("Item");
                while (items.hasNext()) {
                    Element item = items.next();
                    try {
                        processCatalogItem(deviceIdentification, item);
                    } catch (Exception itemFailure) {
                        log.error("[CatalogNotify] 设备: {}, 处理目录项异常",
                                deviceIdentification, itemFailure);
                    }
                }
                return null;
            });
        } catch (Exception guardFailure) {
            log.error("[CatalogNotify] 设备级串行处理失败: device={}", deviceIdentification, guardFailure);
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element element) {
        log.info("[CatalogNotify-Platform] 收到平台级联目录变更通知");
    }

    private void acknowledge(RequestEvent evt, String deviceIdentification) {
        try {
            responseAck((SIPRequest) evt.getRequest(), Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException failure) {
            log.error("[CatalogNotify回复失败] 设备: {}, 错误: {}", deviceIdentification, failure.getMessage());
        }
    }

    private void processCatalogItem(String deviceIdentification, Element item) {
        String channelIdentification = XmlUtil.getText(item, "DeviceID");
        if (StrUtil.isBlank(channelIdentification)) {
            log.warn("[CatalogNotify] 设备: {}, 拒绝空DeviceID目录项", deviceIdentification);
            return;
        }
        String event = XmlUtil.getText(item, "Event");
        if (StrUtil.isBlank(event)) {
            log.warn("[CatalogNotify] 设备: {}, 通道: {}, 缺少Event，拒绝增量项",
                    deviceIdentification, channelIdentification);
            return;
        }

        String normalizedEvent = event.toUpperCase(Locale.ROOT);
        String name = XmlUtil.getText(item, "Name");
        switch (normalizedEvent) {
            case "ON" -> {
                log.info("[CatalogNotify] 设备: {}, 通道: {} ({}) 上线",
                        deviceIdentification, channelIdentification, name);
                videoChannelService.updateOnlineStatus(deviceIdentification, channelIdentification, true);
            }
            case "OFF" -> {
                log.info("[CatalogNotify] 设备: {}, 通道: {} ({}) 下线",
                        deviceIdentification, channelIdentification, name);
                videoChannelService.updateOnlineStatus(deviceIdentification, channelIdentification, false);
            }
            case "ADD" -> {
                log.info("[CatalogNotify] 设备: {}, 通道: {} ({}) 新增",
                        deviceIdentification, channelIdentification, name);
                handleAddOrUpdate(deviceIdentification, item, false);
            }
            case "UPDATE" -> {
                log.info("[CatalogNotify] 设备: {}, 通道: {} ({}) 更新",
                        deviceIdentification, channelIdentification, name);
                handleAddOrUpdate(deviceIdentification, item, true);
            }
            case "DEL" -> {
                log.info("[CatalogNotify] 设备: {}, 通道: {} ({}) 删除通知按离线保留",
                        deviceIdentification, channelIdentification, name);
                videoChannelService.updateOnlineStatus(deviceIdentification, channelIdentification, false);
            }
            default -> log.warn("[CatalogNotify] 设备: {}, 通道: {}, 非法Event: {}",
                    deviceIdentification, channelIdentification, event);
        }
    }

    private void handleAddOrUpdate(String deviceIdentification, Element item, boolean partialUpdate) {
        VideoChannel channel = CatalogChannelParser.parseItem(deviceIdentification, item);
        if (partialUpdate && StrUtil.isBlank(XmlUtil.getText(item, "Status"))) {
            channel.setOnlineStatus(null);
        }
        videoChannelService.syncChannels(
                deviceIdentification, Collections.singletonList(channel));
    }
}
