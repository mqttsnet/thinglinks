package com.mqttsnet.thinglinks.video.onvif;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.OnvifDeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.onvif.OnvifDevice;
import com.mqttsnet.thinglinks.video.dto.onvif.OnvifProfile;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ChannelTypeEnum;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;

/**
 * ONVIF 业务 facade：扫描 → 取详情 → 取 RTSP URL → 注册成 RTSP 设备。
 *
 * <p>本类把 ONVIF 协议特性收口在内，对外提供"局域网扫描"和"导入为可点播设备"两个高层操作。
 * 真正的拉流流程在导入后复用 {@link com.mqttsnet.thinglinks.video.service.stream.RtspPlayService}，
 * 因为 ONVIF 标准就是 SOAP 控制 + RTSP 取流——把 RTSP URL 抓到手以后，二者完全一致。
 *
 * @author mqttsnet
 * @since 2026-04-25
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class OnvifService {

    private final OnvifDiscoveryService onvifDiscoveryService;
    private final OnvifSoapClient onvifSoapClient;
    private final VideoDeviceService videoDeviceService;

    private final VideoChannelService videoChannelService;

    private final OnvifAlarmService onvifAlarmService;

    /**
     * 扫描局域网内 ONVIF 设备，返回列表（不写库，前端展示给用户挑选导入）。
     *
     * @param timeoutSeconds 扫描超时秒数（建议 3-5）
     */
    public List<OnvifDevice> discover(int timeoutSeconds) {
        return onvifDiscoveryService.scan(timeoutSeconds);
    }

    /**
     * 拉取指定设备的 Profile 列表（含主码流 / 子码流的分辨率、编码等）。
     */
    public List<OnvifProfile> getProfiles(String xaddr, String username, String password) {
        if (StrUtil.isBlank(xaddr)) {
            throw BizException.wrap("xaddr 不能为空");
        }
        return onvifSoapClient.getProfiles(xaddr, username, password);
    }

    /**
     * 把 ONVIF 设备的某个 Profile 导入成平台 RTSP 设备。
     *
     * <p>动作链：
     * <ol>
     *   <li>SOAP {@code GetStreamUri(profileToken)} 取实际 RTSP 地址</li>
     *   <li>SOAP {@code GetDeviceInformation} 拿厂商 / 型号</li>
     *   <li>构造 VideoDeviceSaveVO（accessProtocol = ONVIF，protocolConfig.streamSource 写入完整 URL）</li>
     *   <li>调用 {@code videoDeviceService.save} 走通用 CRUD 入口（含 RTSP 校验 + 默认通道）</li>
     * </ol>
     *
     * <p>同 host:port 重复导入按刷新处理：设备 ID 是 {@code ONVIF_<host>_<port>}，已存在则更新配置，通道复用。
     */
    public String importDevice(String xaddr, String username, String password, String profileToken,
                               String mediaIdentification, String customName) {
        if (StrUtil.isBlank(xaddr)) {
            throw BizException.wrap("xaddr 不能为空");
        }
        if (StrUtil.isBlank(profileToken)) {
            throw BizException.wrap("profileToken 不能为空");
        }
        if (StrUtil.isBlank(mediaIdentification)) {
            throw BizException.wrap("mediaIdentification（关联流媒体）不能为空");
        }

        String streamUri = onvifSoapClient.getStreamUri(xaddr, username, password, profileToken)
                .orElseThrow(() -> BizException.wrap("ONVIF 设备未返回 RTSP 地址"));
        log.info("[ONVIF 导入] xaddr={}, profileToken={}, streamUri={}", xaddr, profileToken, streamUri);

        Map<String, String> info = onvifSoapClient.getDeviceInformation(xaddr, username, password);

        // PTZ 要发到设备自报的服务地址，导入时一并留存；取不到不阻断导入，只是该设备暂不支持云台
        Map<String, String> services = onvifSoapClient.getServiceAddresses(xaddr, username, password);
        OnvifDeviceConfig onvifConfig = OnvifDeviceConfig.builder()
                .username(username)
                .mediaProfileToken(profileToken)
                .ptzProfileToken(profileToken)
                .deviceServiceUrl(xaddr)
                .mediaServiceUrl(services.get("media"))
                .ptzServiceUrl(services.get("ptz"))
                .eventServiceUrl(services.get("events"))
                .searchServiceUrl(services.get("search"))
                .replayServiceUrl(services.get("replay"))
                .streamUrl(streamUri)
                .build();
        if (StrUtil.isBlank(onvifConfig.getPtzServiceUrl())) {
            log.info("[ONVIF 导入] 设备未上报 PTZ 服务地址，该设备不支持云台: xaddr={}", xaddr);
        }

        // 把 username/password 注入到 RTSP URL 让 ZLM 拉流时携带凭据
        String rtspWithAuth = injectCredentials(streamUri, username, password);

        VideoDeviceProtocolConfig.StreamSource source = VideoDeviceProtocolConfig.StreamSource.builder()
                .url(rtspWithAuth)
                .username(username)
                .onvifProfileToken(profileToken)
                .rtpType("0")
                .build();
        VideoDeviceProtocolConfig protocolConfig = VideoDeviceProtocolConfig.builder()
                .streamSource(source)
                .onvif(onvifConfig)
                .build();

        // 从 xaddr 里提取 host / port，落库供前端展示（实际拉流走 streamSource.url，不依赖此处端口）
        String host = parseHost(xaddr);
        Integer port = parsePort(xaddr);
        VideoDeviceSaveVO saveVO = VideoDeviceSaveVO.builder()
                .accessProtocol(AccessProtocolEnum.ONVIF.getValue())
                .deviceName(StrUtil.blankToDefault(customName, info.getOrDefault("model", "ONVIF Camera")))
                .customName(customName)
                .manufacturer(info.get("manufacturer"))
                .model(info.get("model"))
                .firmware(info.get("firmware"))
                .host(host)
                .port(port)
                .authSecret(password)
                .mediaIdentification(mediaIdentification)
                .protocolConfig(protocolConfig)
                .onlineStatus(Boolean.TRUE)
                .build();

        String deviceIdentification = upsertDevice(saveVO, host, port);
        createChannel(deviceIdentification, saveVO, info, onvifConfig);
        subscribeAlarmIfSupported(deviceIdentification, onvifConfig);
        return deviceIdentification;
    }

    /**
     * 落库设备：没有就新建，已存在就刷新。
     * <p>重新导入是正当操作——用户改了相机的码流配置、或者平台新增了要从设备上取的字段，
     * 都得靠重导刷新。直接 insert 会撞 {@code uk_device_identification}，
     * 界面上只能看到一句「运行SQL出现异常」。
     *
     * @param saveVO 设备信息
     * @param host   主机
     * @param port   端口
     * @return 设备标识
     */
    private String upsertDevice(VideoDeviceSaveVO saveVO, String host, Integer port) {
        String deviceIdentification = videoDeviceService.buildActiveStreamDeviceIdentification(
                AccessProtocolEnum.ONVIF.getValue(), host, port);
        VideoDeviceResultVO existing = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (existing == null) {
            return videoDeviceService.save(saveVO).getDeviceIdentification();
        }
        // 显示名归用户所有：设备表单里能改，重导只是刷新设备自报的配置，不该把用户起的名字冲掉。
        // 覆盖 saveVO 而不是只改 updateVO，是为了让随后建通道时也用保留下来的名字。
        if (StrUtil.isNotBlank(existing.getDeviceName())) {
            saveVO.setDeviceName(existing.getDeviceName());
        }
        if (StrUtil.isNotBlank(existing.getCustomName())) {
            saveVO.setCustomName(existing.getCustomName());
        }
        VideoDeviceUpdateVO updateVO = new VideoDeviceUpdateVO();
        updateVO.setId(existing.getId());
        updateVO.setDeviceIdentification(deviceIdentification);
        updateVO.setAccessProtocol(saveVO.getAccessProtocol());
        updateVO.setDeviceName(saveVO.getDeviceName());
        updateVO.setCustomName(saveVO.getCustomName());
        updateVO.setManufacturer(saveVO.getManufacturer());
        updateVO.setModel(saveVO.getModel());
        updateVO.setFirmware(saveVO.getFirmware());
        updateVO.setHost(saveVO.getHost());
        updateVO.setPort(saveVO.getPort());
        updateVO.setAuthSecret(saveVO.getAuthSecret());
        updateVO.setMediaIdentification(saveVO.getMediaIdentification());
        updateVO.setProtocolConfig(saveVO.getProtocolConfig());
        // onlineStatus 刻意不放进 updateVO：实体更新路径会把它丢掉（在线状态只认带因果时钟的写入）。
        // 但导入过程刚跟设备做完三次 SOAP 往返，这就是它活着的实证，按真实事件上报。
        videoDeviceService.updateDeviceInfo(updateVO);
        videoDeviceService.updateDeviceLiveness(deviceIdentification,
                LocalDateTime.now().format(DatePattern.NORM_DATETIME_FORMATTER),
                Boolean.TRUE, VideoStatusEventClock.next());
        log.info("[ONVIF 导入] 设备已存在，按刷新处理: deviceIdentification={}", deviceIdentification);
        return deviceIdentification;
    }

    /**
     * 设备支持 Events 服务就顺手订阅告警。
     * <p>订阅失败不阻断导入：设备本身已经可用，告警只是少一项；
     * 而且订阅地址是设备临时分配的，本就需要能重建。
     *
     * @param deviceIdentification 设备标识
     * @param onvifConfig          ONVIF 协议配置
     */
    private void subscribeAlarmIfSupported(String deviceIdentification, OnvifDeviceConfig onvifConfig) {
        if (StrUtil.isBlank(onvifConfig.getEventServiceUrl())) {
            log.info("[ONVIF 导入] 设备未上报事件服务地址，跳过告警订阅: deviceIdentification={}",
                    deviceIdentification);
            return;
        }
        try {
            onvifAlarmService.subscribe(deviceIdentification);
        } catch (RuntimeException e) {
            log.warn("[ONVIF 导入] 告警订阅失败，设备仍可正常使用: deviceIdentification={}, error={}",
                    deviceIdentification, e.getMessage());
        }
    }

    /**
     * 为导入的 ONVIF 设备建一条通道。
     * <p>实时监控的设备树是按通道取数的，不建通道设备就在页面上看不见，云台自然也点不到。
     * <p>通道标识沿用设备标识，与 {@code RtspPlayService} 在通道为空时的回落一致，保证拉流对得上。
     *
     * @param deviceIdentification 设备标识
     * @param saveVO               已保存的设备信息
     * @param info                 设备自报的厂商信息
     * @param onvifConfig          ONVIF 协议配置
     */
    private void createChannel(String deviceIdentification, VideoDeviceSaveVO saveVO,
                               Map<String, String> info, OnvifDeviceConfig onvifConfig) {
        VideoChannel channel = new VideoChannel();
        channel.setDeviceIdentification(deviceIdentification);
        channel.setChannelIdentification(deviceIdentification);
        channel.setChannelName(saveVO.getDeviceName());
        // 通道类型编码取自国标，但通道表本身是协议无关的，网络摄像机用 IPC 语义正确且能正常回显
        channel.setChannelType(ChannelTypeEnum.IPC.getValue());
        channel.setManufacturer(info.get("manufacturer"));
        channel.setModel(info.get("model"));
        channel.setHost(saveVO.getHost());
        channel.setPort(saveVO.getPort());
        channel.setOnlineStatus(Boolean.TRUE);
        // 设备没上报 PTZ 服务地址就是没有云台，前端据此决定要不要显示云台面板
        channel.setPtzCapability(StrUtil.isNotBlank(onvifConfig.getPtzServiceUrl()));
        videoChannelService.syncChannels(deviceIdentification, List.of(channel));
        log.info("[ONVIF 导入] 已建通道: deviceIdentification={}, ptzCapability={}",
                deviceIdentification, channel.getPtzCapability());
    }

    /**
     * 从 SOAP 端点里提取 host（如 {@code http://192.168.1.108/onvif/device_service} → {@code 192.168.1.108}）。
     */
    private String parseHost(String xaddr) {
        try {
            return Optional.ofNullable(java.net.URI.create(xaddr).getHost())
                    .filter(StrUtil::isNotBlank)
                    .orElse("0.0.0.0");
        } catch (Exception e) {
            return "0.0.0.0";
        }
    }

    /**
     * 从 SOAP 端点里提取端口；URI 没显式端口时按 scheme 默认（http=80, https=443）。
     */
    private Integer parsePort(String xaddr) {
        try {
            java.net.URI uri = java.net.URI.create(xaddr);
            int p = uri.getPort();
            if (p > 0) {
                return p;
            }
            return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        } catch (Exception e) {
            return 80;
        }
    }

    /**
     * 把 username:password 注入 RTSP URL。多数 ONVIF 设备返回的 URL 不带凭据，
     * 但 ZLM addStreamProxy 需要完整 URL 才能携带认证。
     */
    private String injectCredentials(String url, String username, String password) {
        if (StrUtil.isBlank(username) || StrUtil.isBlank(password) || url == null) {
            return url;
        }
        if (url.contains("@")) {
            // 已含凭据，不重复注入
            return url;
        }
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) {
            return url;
        }
        return url.substring(0, schemeEnd + 3)
                + username + ":" + password + "@"
                + url.substring(schemeEnd + 3);
    }
}
