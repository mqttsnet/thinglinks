package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Description:
 * 从设备档案拼出 RTSP 拉流地址。
 *
 * <p>优先级：{@code protocol_config.streamSource.url} 整串 &gt;
 * {@code host/port + streamPath}（配合 {@code streamSource.username} 与设备的 {@code auth_secret}）。
 *
 * <p>单独成类是因为有两个调用方——点播要用它拿地址去起代理，周期探活要用它拿地址去探。
 * 各拼各的话，两边的优先级规则迟早会漂移，表现是「能播的设备被探成离线」这类最难查的矛盾。
 *
 * <p><b>拼出来的地址可能嵌着用户名口令</b>（{@code rtsp://user:pass@host:port/path}），
 * 调用方一律不得整串落日志。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
public class RtspSourceUrlBuilder {

    /** 默认 RTSP 端口（RFC 2326）。 */
    public static final int DEFAULT_RTSP_PORT = 554;

    /**
     * 拼装设备的 RTSP 拉流地址。
     *
     * @param device 设备档案
     * @return 完整 RTSP 地址；地址信息不足时返回 null
     */
    public String build(VideoDeviceResultVO device) {
        if (device == null) {
            return null;
        }
        VideoDeviceProtocolConfig.StreamSource src = Optional.ofNullable(device.getProtocolConfig())
                .map(VideoDeviceProtocolConfig::getStreamSource).orElse(null);

        // 完整 URL 优先
        if (src != null && StrUtil.isNotBlank(src.getUrl())) {
            return src.getUrl().trim();
        }

        String host = device.getHost();
        if (StrUtil.isBlank(host)) {
            return null;
        }
        int port = Optional.ofNullable(device.getPort()).filter(p -> p > 0).orElse(DEFAULT_RTSP_PORT);
        String path = src != null && StrUtil.isNotBlank(src.getStreamPath()) ? src.getStreamPath() : "/";
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        String username = src != null ? src.getUsername() : null;
        String password = device.getAuthSecret();

        StringBuilder sb = new StringBuilder("rtsp://");
        if (StrUtil.isNotBlank(username)) {
            sb.append(username);
            if (StrUtil.isNotBlank(password)) {
                sb.append(':').append(password);
            }
            sb.append('@');
        }
        sb.append(host).append(':').append(port).append(path);
        return sb.toString();
    }
}
