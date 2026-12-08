package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformRequestAuthenticator;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.control.ControlMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.util.List;
import java.util.Objects;

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

/**
 * 上级平台下发的设备控制（{@code Control} / {@code CmdType=DeviceControl}）。
 *
 * <p>报文里的 {@code DeviceID} 是<b>对上级暴露</b>的通道编号，可能是镜像编号而不是设备真实编号，
 * 所以必须经 {@link SuperiorChannelAuthorizationService} 换回内部的设备与通道，
 * 顺带完成「这个通道确实分配给了这个平台」的授权判定。跳过这一步等于任何一个注册上来的
 * 上级平台都能控制我方全部摄像机。</p>
 *
 * <p>控制值取哪个子元素由 {@link DeviceControlTypeEnum} 决定，不接受任意标签——
 * 否则上级可以借这条链路把任意 XML 片段透传进下级设备。</p>
 */
@Slf4j
@Component
public class DeviceControlFromSuperiorMessageHandler extends SIPRequestProcessorParent
        implements InitializingBean, IMessageHandler {

    /**
     * {@code CmdTypeEnum} 里没有 DeviceControl 取值（它只覆盖查询与通知类命令），
     * 控制类命令的类型标识由 {@link DeviceControlTypeEnum} 承担，这里的 CmdType 用字面量。
     */
    private static final String CMD_TYPE = "DeviceControl";

    /** 允许上级转发的控制类型。拉框放大与看守位没有结构化构造，不在此列。 */
    private static final List<DeviceControlTypeEnum> FORWARDABLE = List.of(
            DeviceControlTypeEnum.PTZ,
            DeviceControlTypeEnum.TELE_BOOT,
            DeviceControlTypeEnum.RECORD,
            DeviceControlTypeEnum.GUARD,
            DeviceControlTypeEnum.ALARM,
            DeviceControlTypeEnum.I_FRAME);

    private final ControlMessageHandler controlHandlers;
    private final SuperiorPlatformRequestAuthenticator superiorRequests;
    private final SuperiorChannelAuthorizationService channelAuthorization;
    private final DeviceControlService deviceControls;

    public DeviceControlFromSuperiorMessageHandler(
            ControlMessageHandler controlHandlers,
            SuperiorPlatformRequestAuthenticator superiorRequests,
            SuperiorChannelAuthorizationService channelAuthorization,
            DeviceControlService deviceControls) {
        this.controlHandlers = Objects.requireNonNull(controlHandlers, "controlHandlers");
        this.superiorRequests = Objects.requireNonNull(superiorRequests, "superiorRequests");
        this.channelAuthorization = Objects.requireNonNull(channelAuthorization, "channelAuthorization");
        this.deviceControls = Objects.requireNonNull(deviceControls, "deviceControls");
    }

    @Override
    public void afterPropertiesSet() {
        controlHandlers.addHandler(CMD_TYPE, this);
    }

    /**
     * 设备发来的控制指令没有意义：控制是平台到设备的单向动作。
     */
    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO device, Element element) {
        acknowledge((SIPRequest) evt.getRequest(), Response.FORBIDDEN,
                "device-origin DeviceControl is unsupported");
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo routedPlatform, Element root) {
        SIPRequest request = (SIPRequest) evt.getRequest();

        String exposedId = StrUtil.trim(getText(root, "DeviceID"));
        if (StrUtil.isBlank(exposedId)) {
            acknowledge(request, Response.BAD_REQUEST, "DeviceControl requires DeviceID");
            return;
        }
        DeviceControlTypeEnum controlType = resolveControlType(root);
        if (controlType == null) {
            acknowledge(request, Response.BAD_REQUEST, "DeviceControl carries no forwardable command");
            return;
        }
        String controlValue = StrUtil.trim(getText(root, controlType.getValue()));

        try {
            VideoPlatform platform = superiorRequests.requireRegistered(routedPlatform, request);
            SuperiorChannelAuthorizationService.AuthorizedChannel channel =
                    channelAuthorization.requireUnique(platform, exposedId);

            deviceControls.deviceControl(channel.deviceIdentification(),
                    channel.channelIdentification(), controlType.getValue(), controlValue);

            acknowledge(request, Response.OK, null);
        } catch (SuperiorPlatformRequestAuthenticator.AuthenticationException
                 | SuperiorChannelAuthorizationService.AuthorizationException denied) {
            log.warn("[级联设备控制被拒] platformId={}, exposedId={}, type={}, reason={}",
                    routedPlatform == null ? null : routedPlatform.getId(), exposedId,
                    controlType.getValue(), SensitiveLogSanitizer.sanitize(denied.getMessage()));
            acknowledge(request, Response.FORBIDDEN, "DeviceControl authorization denied");
        } catch (RuntimeException failure) {
            log.warn("[级联设备控制失败] platformId={}, exposedId={}, type={}, error={}",
                    routedPlatform == null ? null : routedPlatform.getId(), exposedId,
                    controlType.getValue(), SensitiveLogSanitizer.sanitize(failure.getMessage()));
            acknowledge(request, Response.SERVICE_UNAVAILABLE, "DeviceControl forwarding failed");
        }
    }

    /**
     * 按白名单在报文里找控制子元素。
     *
     * <p>只认 {@link #FORWARDABLE} 里列的标签，命中第一个就用它。
     * 不按「取第一个未知子元素」来推断，是为了不让上级借这条链路透传任意 XML。</p>
     *
     * @param root {@code Control} 根元素
     * @return 命中的控制类型，都没命中返回 null
     */
    private DeviceControlTypeEnum resolveControlType(Element root) {
        for (DeviceControlTypeEnum candidate : FORWARDABLE) {
            if (root.element(candidate.getValue()) != null) {
                return candidate;
            }
        }
        return null;
    }

    private void acknowledge(SIPRequest request, int status, String reason) {
        try {
            if (reason == null) {
                responseAck(request, status);
            } else {
                responseAck(request, status, reason);
            }
        } catch (SipException | InvalidArgumentException | ParseException failure) {
            log.warn("级联设备控制应答失败: status={}, error={}", status,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }
}
