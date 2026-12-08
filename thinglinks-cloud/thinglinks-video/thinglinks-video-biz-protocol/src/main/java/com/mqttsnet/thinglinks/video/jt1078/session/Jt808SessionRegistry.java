package com.mqttsnet.thinglinks.video.jt1078.session;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * JT/T 808 终端会话注册表，按终端手机号索引在线连接。
 *
 * <p>一个终端手机号同时只保留一条连接。终端换网（4G 切 Wi-Fi）或异常重连时，
 * 旧连接往往还没被 TCP 判死，此时新连接到达会把旧连接顶掉。
 *
 * <p><b>移除会话必须带上会话实例做比对</b>：终端快速重连时，
 * 新连接可能先完成注册并覆盖表项，随后旧连接的 {@code channelInactive} 才触发。
 * 若按手机号无条件删除，会把刚建好的新会话误删，表现为「终端反复上下线」。
 * {@link ConcurrentHashMap#remove(Object, Object)} 的原子语义正好用于此处。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class Jt808SessionRegistry {

    private final Map<String, Jt808Session> sessions = new ConcurrentHashMap<>();

    /**
     * 注册会话，并顶掉同一手机号上的旧连接。
     *
     * @param simNumber 终端手机号
     * @param session   新会话
     * @return 被顶掉的旧会话，没有则为空
     */
    public Optional<Jt808Session> register(String simNumber, Jt808Session session) {
        Jt808Session previous = sessions.put(simNumber, session);
        if (previous != null && previous != session) {
            log.info("[JT808] 终端重复接入，关闭旧连接: sim={}, 旧={}, 新={}",
                    simNumber, previous.remoteAddress(), session.remoteAddress());
            previous.getChannel().close();
            return Optional.of(previous);
        }
        return Optional.empty();
    }

    /**
     * 按手机号查在线会话。
     *
     * @param simNumber 终端手机号
     * @return 会话，不在线则为空
     */
    public Optional<Jt808Session> find(String simNumber) {
        if (simNumber == null || simNumber.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessions.get(simNumber));
    }

    /**
     * 移除会话。仅当表内当前会话正是传入实例时才移除。
     *
     * @param simNumber 终端手机号
     * @param session   期望被移除的会话实例
     * @return 实际移除返回 true；表项已被更新的连接占据则返回 false
     */
    public boolean remove(String simNumber, Jt808Session session) {
        if (simNumber == null || session == null) {
            return false;
        }
        boolean removed = sessions.remove(simNumber, session);
        if (!removed) {
            log.debug("[JT808] 会话已被更新的连接取代，跳过移除: sim={}, remote={}",
                    simNumber, session.remoteAddress());
        }
        return removed;
    }

    /**
     * 当前在线终端数。
     *
     * @return 在线数量
     */
    public int onlineCount() {
        return sessions.size();
    }

    /**
     * 全部在线会话的只读视图。
     *
     * @return 会话集合
     */
    public Collection<Jt808Session> all() {
        return Collections.unmodifiableCollection(sessions.values());
    }
}
