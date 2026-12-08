package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Description:
 * 按会话的接入协议挑音频下发实现。
 *
 * <p>查不到就返回空，调用方按国标原路走。国标故意不注册实现——它的下发逻辑连着出站资源租约，
 * 搬出来只会把风险引进一个本来稳定的路径。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
public class TalkMediaStarterRegistry {

    private final Map<String, TalkMediaStarter> starters;

    /**
     * @param starterList Spring 注入的全部实现
     */
    public TalkMediaStarterRegistry(List<TalkMediaStarter> starterList) {
        this.starters = starterList.stream()
                .collect(Collectors.toUnmodifiableMap(
                        starter -> starter.accessProtocol().toUpperCase(Locale.ROOT),
                        Function.identity()));
        log.info("[对讲] 注册音频下发实现 {} 种: {}", starters.size(), starters.keySet());
    }

    /**
     * @param session 对讲会话
     * @return 该协议的下发实现；没有则为空，调用方走国标原路
     */
    public Optional<TalkMediaStarter> resolve(AudioBroadcastSession session) {
        if (session == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(
                starters.get(session.resolvedAccessProtocol().toUpperCase(Locale.ROOT)));
    }
}
