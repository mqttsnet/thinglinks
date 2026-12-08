package com.mqttsnet.thinglinks.video.dto.jt1078;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * 一路对讲下行的接收端点：哪个副本、在哪个端口等坐席音频。
 *
 * <p>写成 POJO 而不是 record，是因为它要进 Redis：缓存序列化器按无参构造 + setter 还原对象，
 * record 没有无参构造，写得进去读不回来（表现是读取时抛序列化异常，而写入那一步毫无征兆）。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Jt1078TalkEndpoint implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 流媒体节点能访问到的本服务地址 */
    private String host;

    /** 本副本监听的接收端口 */
    private int port;

    /** 对讲会话号，停止时用它匹配 */
    private String sessionId;
}
