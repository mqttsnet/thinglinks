package com.mqttsnet.thinglinks.video.listener;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaArrivalEvent;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Description:
 * 代理流到达即认定主动拉流设备存活。
 *
 * <p>RTSP / ONVIF 是平台让 ZLM 主动去拉，设备不注册也不发心跳，心跳超时扫描按协议整类跳过，
 * 于是它们从建档起就一直显示在线。这里补上「在线」这一侧的真实来源：
 * 流真的从摄像机流到了流媒体节点，这是设备活着的硬证据，比任何探测都强——
 * 探测只说明管理端口通，出流才说明它真的在干活。
 *
 * <p><b>只写在线、不写离线</b>：流离开（{@code on_stream_changed} 的 regist=false）
 * 绝大多数时候是无人观看触发的拆流，不是设备没了；据此判离线会把正常设备成片误杀。
 * 离线由两条路负责——拉流代理注册失败（设备当场没应答，见 {@code RtspPlayService}）
 * 与 ONVIF 周期探测连续失败。
 *
 * <p>回调只带 app 与 stream，认不出设备：流标识是设备通道的稳定哈希，不可逆。
 * 靠起代理时写下的代理授权记录反查归属，与录像归属用的是同一份记录、同一套解析。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RtspProxyLivenessListener {

    /** 拉流代理独占的 app，与国标推流的 rtp 分开。 */
    private static final String APP_PROXY = "proxy";

    private final StreamInfoManager streamInfoManager;
    private final VideoDeviceService videoDeviceService;
    private final ContextAwareExecutor contextAwareExecutor;
    @Qualifier("videoDefaultExecutor") private final ThreadPoolExecutor videoDefaultExecutor;

    /**
     * 流媒体节点上有流到达。
     *
     * <p>异步执行：这里会查库写库，而调用方是 ZLM 的回调线程，阻塞它会拖慢整个节点的 hook 处理。
     * 租户上下文由 {@code ContextAwareExecutor} 从 hook 线程带过去——代理授权的缓存键是租户级的，
     * 没有租户上下文会直接抛。
     *
     * @param event 流到达事件
     */
    @EventListener
    public void onMediaArrival(MediaArrivalEvent event) {
        if (event == null || !APP_PROXY.equals(event.getApp())) {
            return;
        }
        String mediaIdentification = event.getMediaServer() == null
                ? null : event.getMediaServer().getMediaIdentification();
        String app = event.getApp();
        String stream = event.getStream();
        if (StrUtil.isBlank(mediaIdentification) || StrUtil.isBlank(stream)) {
            return;
        }
        contextAwareExecutor.executeWithContext(() -> {
            markDeviceOnline(mediaIdentification, app, stream);
            return null;
        }, videoDefaultExecutor);
    }

    /**
     * 反查归属并按需置在线。
     *
     * <p>查不到归属就放过：国标推流也会产生流到达事件，只是不在 proxy 这个 app 下；
     * 而代理授权记录有 12 小时 TTL，平台异常重启后的残留流也可能查不到。两种都不是错误。
     */
    private void markDeviceOnline(String mediaIdentification, String app, String stream) {
        try {
            MediaRecordMp4EventListener.RecordOwner owner = MediaRecordMp4EventListener.parseOwner(
                    streamInfoManager.resolveProxyStreamOwner(mediaIdentification, app, stream));
            if (owner == null) {
                return;
            }
            String deviceIdentification = owner.deviceIdentification();
            VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (device == null) {
                return;
            }
            // 已经是在线就不写：每次起播都写一遍会连带做缓存刷新与通道联动，纯属白费
            if (Boolean.TRUE.equals(device.getOnlineStatus())) {
                return;
            }
            boolean flipped = videoDeviceService.updateDeviceLiveness(deviceIdentification,
                    LocalDateTime.now().format(DatePattern.NORM_DATETIME_FORMATTER),
                    Boolean.TRUE, VideoStatusEventClock.next());
            if (flipped) {
                log.info("[代理流存活] 流已到达，设备置为在线: deviceIdentification={}, app={}, stream={}",
                        deviceIdentification, app, stream);
            }
        } catch (RuntimeException failure) {
            // 这是 ZLM 回调派生出来的旁路动作，失败不能影响出流本身
            log.warn("[代理流存活] 在线状态落库失败: app={}, stream={}, errorType={}",
                    app, stream, failure.getClass().getSimpleName());
        }
    }
}
