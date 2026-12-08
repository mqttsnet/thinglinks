package com.mqttsnet.thinglinks.video.jt1078.session;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Header;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import lombok.Getter;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Description:
 * 一个 JT/T 808 终端的连接会话。
 *
 * <p>会话与 TCP 连接一一对应，随连接建立而创建、随连接关闭而销毁。
 * 终端在鉴权通过前只允许发注册与鉴权消息，其余消息一律拒绝——
 * 这一约束由 {@link com.mqttsnet.thinglinks.video.jt1078.server.Jt808ChannelHandler} 执行。
 *
 * <p>下行消息的流水号由会话自增维护。流水号是 WORD，溢出后回绕到 0，
 * 这是标准允许的行为，终端按流水号做应答匹配而不是做顺序校验。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Getter
public class Jt808Session {

    /** 把会话挂在 Netty Channel 上的键。 */
    public static final AttributeKey<Jt808Session> ATTR = AttributeKey.valueOf("jt808.session");

    /** 终端手机号（SIM 卡号），注册消息到达前为空。 */
    private volatile String simNumber;

    /** 承载该会话的连接。 */
    private final Channel channel;

    /** 会话建立时刻（毫秒）。 */
    private final long createdAt = System.currentTimeMillis();

    /** 是否已通过鉴权。 */
    private volatile boolean authenticated;

    /** 终端使用的协议版本，true 表示 2019 版。默认按 2019 版应答，收到首条消息后按实际版本纠正。 */
    private volatile boolean version2019 = true;

    /** 最近一次收到任意消息的时刻（毫秒），用于超时判定。 */
    private volatile long lastActiveAt = System.currentTimeMillis();

    /**
     * 会话所属租户 ID，首次路由成功后记住。
     *
     * <p>记在会话上是为了省掉每条心跳都去反查一次全局索引；索引在建档时写入，
     * 一条连接活着的期间不会变。
     */
    private volatile Long tenantId;

    /** 会话所属组织 ID，与 {@link #tenantId} 同批写入，只用于写入审计。 */
    private volatile Long createdOrgId;

    private final AtomicInteger serialNoGenerator = new AtomicInteger(0);

    /**
     * @param channel 承载该会话的连接
     */
    public Jt808Session(Channel channel) {
        this.channel = channel;
    }

    /**
     * 绑定终端手机号。注册与鉴权消息都会携带，取首次到达的值。
     *
     * @param simNumber 终端手机号
     */
    public void bindSimNumber(String simNumber) {
        this.simNumber = simNumber;
    }

    /**
     * 记住本会话路由到的租户。
     *
     * @param tenantId     租户 ID
     * @param createdOrgId 组织 ID
     */
    public void bindTenant(Long tenantId, Long createdOrgId) {
        this.tenantId = tenantId;
        this.createdOrgId = createdOrgId;
    }

    /**
     * 标记鉴权通过。
     */
    public void markAuthenticated() {
        this.authenticated = true;
    }

    /**
     * 记录终端协议版本，使平台应答与终端保持一致。
     *
     * <p>2013 版终端收到 2019 版应答会因消息头长度不符而丢弃，且不给任何反馈。
     *
     * @param version2019 是否 2019 版
     */
    public void recordProtocolVersion(boolean version2019) {
        this.version2019 = version2019;
    }

    /**
     * 刷新活跃时刻。
     */
    public void touch() {
        this.lastActiveAt = System.currentTimeMillis();
    }

    /**
     * 生成下一个下行流水号。
     *
     * @return 流水号，取值 0 到 65535
     */
    public int nextSerialNo() {
        return serialNoGenerator.getAndIncrement() & 0xffff;
    }

    /**
     * 构造一条以本会话身份下发的消息。
     *
     * @param messageId 消息 ID
     * @param body      消息体
     * @return 待下发的消息
     */
    public Jt808Message buildDownlink(int messageId, byte[] body) {
        Jt808Header header = Jt808Header.builder()
                .messageId(messageId)
                .simNumber(simNumber)
                .serialNo(nextSerialNo())
                .version2019(version2019)
                .build();
        return Jt808Message.builder().header(header).body(body).build();
    }

    /**
     * 下发一条消息。
     *
     * @param message 待下发消息
     */
    public void send(Jt808Message message) {
        if (channel.isActive()) {
            channel.writeAndFlush(message);
        }
    }

    /**
     * 连接是否仍然可用。
     *
     * @return 可用返回 true
     */
    public boolean isActive() {
        return channel != null && channel.isActive();
    }

    /**
     * 远端地址，用于日志。
     *
     * @return 远端地址字符串
     */
    public String remoteAddress() {
        return channel == null || channel.remoteAddress() == null
                ? "unknown" : channel.remoteAddress().toString();
    }

    /**
     * 远端主机，用于登记连接来源。
     *
     * @return 主机地址；取不到返回 null
     */
    public String remoteHost() {
        return channel != null && channel.remoteAddress() instanceof InetSocketAddress address
                ? address.getAddress().getHostAddress() : null;
    }

    /**
     * 远端端口，用于登记连接来源。
     *
     * @return 端口；取不到返回 null
     */
    public Integer remotePort() {
        return channel != null && channel.remoteAddress() instanceof InetSocketAddress address
                ? address.getPort() : null;
    }
}
