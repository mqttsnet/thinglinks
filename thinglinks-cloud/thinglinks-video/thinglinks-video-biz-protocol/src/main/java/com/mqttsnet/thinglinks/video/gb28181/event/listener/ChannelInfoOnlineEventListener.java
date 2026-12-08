package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoChannelCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Description:
 * 通道上线事件监听者
 * <p>
 * 从 DB 拉最新通道信息并缓存到 Redis。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-17
 */
@Slf4j
@Component
public class ChannelInfoOnlineEventListener {

    @Autowired
    private VideoCacheDataHelper videoCacheDataHelper;

    @Autowired
    private VideoChannelService videoChannelService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleOnlineEvent(ChannelInfoOnlineEvent event) {
        var source = event.getSource();
        if (source == null) {
            return;
        }
        String channelIdentification = source.getChannelIdentification();
        log.info("[通道上线事件监听] 设备: {}, 通道: {}",
                source.getDeviceIdentification(), channelIdentification);
        try {
            var latest = videoChannelService.getByChannelIdentification(channelIdentification);
            if (latest == null) {
                latest = source;
            }
            var cacheVO = BeanPlusUtil.toBeanIgnoreError(latest, VideoChannelCacheVO.class);
            videoCacheDataHelper.setChannelInfo(cacheVO);
        } catch (Exception e) {
            log.warn("[通道上线事件监听] 缓存刷新失败，回退为清缓存: channelIdentification={}",
                    channelIdentification, e);
            evictCacheQuietly(channelIdentification);
        }
    }

    private void evictCacheQuietly(String channelIdentification) {
        try {
            videoCacheDataHelper.removeChannelInfo(channelIdentification);
        } catch (Exception e) {
            log.warn("[通道上线事件监听] 清理缓存失败，忽略异常: channelIdentification={}",
                    channelIdentification, e);
        }
    }
}
