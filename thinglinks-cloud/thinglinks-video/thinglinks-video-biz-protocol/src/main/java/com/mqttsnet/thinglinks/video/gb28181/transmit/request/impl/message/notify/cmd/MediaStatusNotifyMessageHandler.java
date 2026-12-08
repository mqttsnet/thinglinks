package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.NotifyMessageHandler;
import com.mqttsnet.thinglinks.video.service.stream.DownloadService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import javax.sip.message.Response;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

/** Handles GB28181 MediaStatus notifications without duplicating stream release logic. */
@Slf4j
@Component
public class MediaStatusNotifyMessageHandler extends SIPRequestProcessorParent
        implements InitializingBean, IMessageHandler {

    private static final String SESSION_TERMINATED_NOTIFY_TYPE = "121";

    @Autowired
    private NotifyMessageHandler notifyMessageHandler;

    @Autowired
    private InviteSessionService inviteSessionService;

    @Autowired
    private PlaybackService playbackService;

    @Autowired
    private DownloadService downloadService;

    @Override
    public void afterPropertiesSet() {
        notifyMessageHandler.addHandler(CmdTypeEnum.MEDIA_STATUS.getValue(), this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        acknowledge(evt, deviceInfo);
        if (deviceInfo == null || element == null
                || !SESSION_TERMINATED_NOTIFY_TYPE.equals(getText(element, "NotifyType"))) {
            return;
        }

        String deviceIdentification = deviceInfo.getDeviceIdentification();
        List<SsrcTransaction> snapshot;
        try {
            List<SsrcTransaction> transactions =
                    inviteSessionService.getAllTransactions(deviceIdentification);
            snapshot = transactions == null
                    ? Collections.emptyList() : new ArrayList<>(transactions);
        } catch (Exception failure) {
            log.warn("[MediaStatus] 读取会话失败: deviceIdentification={}, reason={}",
                    deviceIdentification, SensitiveLogSanitizer.sanitize(failure.getMessage()));
            return;
        }

        for (SsrcTransaction transaction : snapshot) {
            stopTransaction(deviceIdentification, transaction);
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element element) {
        acknowledge(evt, null);
    }

    private void stopTransaction(String deviceIdentification, SsrcTransaction transaction) {
        if (transaction == null) {
            return;
        }
        InviteSessionTypeEnum type = transaction.getType();
        String channelIdentification = transaction.getChannelIdentification();
        String callId = transaction.getCallId();
        if (StrUtil.isBlank(callId)) {
            log.info("[MediaStatus] 忽略缺少Call-ID的会话快照: deviceIdentification={}, channelIdentification={}, type={}",
                    deviceIdentification, channelIdentification, type);
            return;
        }
        try {
            if (InviteSessionTypeEnum.PLAYBACK.equals(type)) {
                playbackService.stopPlayback(deviceIdentification, channelIdentification, callId);
            } else if (InviteSessionTypeEnum.DOWNLOAD.equals(type)) {
                downloadService.stopDownload(deviceIdentification, channelIdentification, callId);
            }
        } catch (Exception failure) {
            log.warn("[MediaStatus] 停止会话失败: deviceIdentification={}, channelIdentification={}, type={}, reason={}",
                    deviceIdentification, channelIdentification, type,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }

    private void acknowledge(RequestEvent evt, VideoDeviceResultVO deviceInfo) {
        try {
            SIPRequest request = evt == null ? null : (SIPRequest) evt.getRequest();
            responseAck(request, Response.OK);
        } catch (Exception failure) {
            log.warn("[MediaStatus] 回复200失败: deviceIdentification={}, reason={}",
                    deviceInfo == null ? "" : deviceInfo.getDeviceIdentification(),
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }
}
