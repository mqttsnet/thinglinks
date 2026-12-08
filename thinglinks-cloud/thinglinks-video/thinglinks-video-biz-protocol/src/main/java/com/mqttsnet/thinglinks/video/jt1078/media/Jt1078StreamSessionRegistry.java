package com.mqttsnet.thinglinks.video.jt1078.media;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * JT/T 1078 转推会话注册表。
 *
 * <p>由播放流程在下发实时音视频请求之前登记，媒体服务端收到流后据此查找转推目的地。
 * 找不到会话的流会被丢弃并记日志——这通常意味着终端在平台不知情的情况下推流，
 * 比如平台重启后终端仍在推上一轮的流。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class Jt1078StreamSessionRegistry {

    private final Map<String, Jt1078StreamSession> sessions = new ConcurrentHashMap<>();

    /**
     * 登记一条转推会话。
     *
     * @param session 会话
     */
    public void register(Jt1078StreamSession session) {
        Jt1078StreamSession previous = sessions.put(session.key(), session);
        if (previous != null) {
            log.info("[JT1078] 转推会话被新会话取代: key={}, 旧SSRC={}, 新SSRC={}",
                    session.key(), previous.getSsrc(), session.getSsrc());
        }
        log.info("[JT1078] 登记转推会话: key={}, 目的地={}:{}, ssrc={}, stream={}",
                session.key(), session.getMediaHost(), session.getMediaPort(),
                session.getSsrc(), session.getStreamId());
    }

    /**
     * 查找转推会话。
     *
     * @param simNumber 终端手机号
     * @param channelNo 逻辑通道号
     * @return 会话，未登记则为空
     */
    public Optional<Jt1078StreamSession> find(String simNumber, int channelNo) {
        return Optional.ofNullable(sessions.get(Jt1078StreamSession.key(simNumber, channelNo)));
    }

    /**
     * 移除转推会话。
     *
     * @param simNumber 终端手机号
     * @param channelNo 逻辑通道号
     * @return 被移除的会话，不存在则为空
     */
    /**
     * 按流媒体侧的流标识反查会话。
     *
     * <p>ZLM 的流就绪回调只认得 app 与 stream，回不到终端和通道上；
     * 而平台起流时是拿 SSRC 当流标识的，这里就是那条反向的路。
     *
     * @param streamId 流标识
     * @return 命中的会话
     */
    public Optional<Jt1078StreamSession> findByStreamId(String streamId) {
        if (streamId == null || streamId.isBlank()) {
            return Optional.empty();
        }
        return sessions.values().stream()
                .filter(session -> streamId.equals(session.getStreamId()))
                .findFirst();
    }

    public Optional<Jt1078StreamSession> remove(String simNumber, int channelNo) {
        Jt1078StreamSession removed = sessions.remove(Jt1078StreamSession.key(simNumber, channelNo));
        if (removed != null) {
            log.info("[JT1078] 移除转推会话: key={}", removed.key());
        }
        return Optional.ofNullable(removed);
    }

    /**
     * 移除某终端的全部转推会话。
     *
     * @param simNumber 终端手机号
     * @return 移除的会话数
     */
    public int removeAll(String simNumber) {
        String prefix = simNumber + "#";
        int before = sessions.size();
        sessions.keySet().removeIf(key -> key.startsWith(prefix));
        int removed = before - sessions.size();
        if (removed > 0) {
            log.info("[JT1078] 终端下线，清理转推会话: sim={}, 数量={}", simNumber, removed);
        }
        return removed;
    }

    /**
     * 当前转推会话数。
     *
     * @return 会话数
     */
    public int activeCount() {
        return sessions.size();
    }

    /**
     * 全部会话的只读视图。
     *
     * @return 会话集合
     */
    public Collection<Jt1078StreamSession> all() {
        return Collections.unmodifiableCollection(sessions.values());
    }
}
