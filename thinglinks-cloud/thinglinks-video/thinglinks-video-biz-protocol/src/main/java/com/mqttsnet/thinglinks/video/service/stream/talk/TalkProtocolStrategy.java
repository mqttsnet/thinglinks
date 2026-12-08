package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;

/**
 * Description:
 * 对讲的协议相关部分。
 *
 * <p>会话模型、推流令牌、状态机、恢复与清理都是协议无关的，由 {@code BroadcastService} 统一负责；
 * 真正因协议而异的只有三件事，全部收在这个接口里：
 * <ul>
 *   <li>建会话前要满足什么前置（国标要求先有一路在播的实时流，车载终端不要求）</li>
 *   <li>会话占位后到通知设备之间怎么复核（关 TOCTOU）</li>
 *   <li>怎么通知设备开始对讲（国标发 SIP MESSAGE，车载终端发 0x9101）</li>
 * </ul>
 *
 * <p>协议相关的中间状态由各实现自己定义在 {@link TalkPreparation} 的实现里，
 * 接口本身不认识 PlaySnapshot 或 0x9101 这类东西——加一种协议不需要改这里，也改不到国标。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public interface TalkProtocolStrategy {

    /**
     * @return 本策略负责的接入协议取值
     */
    String accessProtocol();

    /**
     * 建会话前的前置校验。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @return 本次会话的协议相关快照
     */
    TalkPreparation prepare(String deviceIdentification, String channelIdentification);

    /**
     * 会话占位之后、通知设备之前的复核。
     *
     * <p>存在的意义是关掉「校验通过」到「指令外发」之间的 TOCTOU 窗口：这中间设备可能掉线、
     * 流可能断、节点可能不可用。复核不通过必须抛异常，由上层把会话标记失败。
     *
     * @param preparation           {@link #prepare} 的产物
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @return 最终用于拼推流地址的流媒体节点
     */
    VideoMediaServerResultDTO reconfirm(TalkPreparation preparation,
                                        String deviceIdentification,
                                        String channelIdentification);

    /**
     * 通知设备开始对讲。
     *
     * @param preparation 复核通过的准备结果
     * @param session     已落库的会话
     * @return 通知结果
     */
    TalkNotifyOutcome notifyDevice(TalkPreparation preparation, AudioBroadcastSession session);

    /**
     * 用户主动停止之后的收尾。
     *
     * <p>各协议要收的东西完全不同：国标是挂断 SIP 对话，车载终端是停节点发送、关接收端口、
     * 下发停止指令。会话已经落成终态，这里做的都是尽力而为，失败不改变停止的结果。
     *
     * @param session 已落成终态的会话快照
     */
    void release(AudioBroadcastSession session);

    /**
     * 丢弃一份没能用上的准备结果。
     *
     * <p>{@link #prepare} 到会话落库之间还会失败（占位撞车、外发前复核不通过），
     * 那时会话尚不存在，{@link #release} 无从谈起，而准备阶段占下的资源必须还回去。
     * 国标在准备阶段只做校验、不占资源，因此默认什么都不做。
     *
     * @param preparation {@link #prepare} 的产物
     */
    default void discard(TalkPreparation preparation) {
        // 默认无事可做
    }
}
