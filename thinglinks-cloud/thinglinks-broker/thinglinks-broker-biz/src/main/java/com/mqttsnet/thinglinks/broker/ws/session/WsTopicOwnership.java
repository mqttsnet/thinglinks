package com.mqttsnet.thinglinks.broker.ws.session;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.hutool.core.util.StrUtil;
import lombok.experimental.UtilityClass;

/**
 * WS 上行 topic 归属判定 ── 设备只能往自己名下的平台 topic 发。
 *
 * <h3>为什么必须在接入层判</h3>
 * 下游 {@code AbstractMessageHandler#resolveDeviceCache} 是<b>按 topic 里的设备段回源</b>的:
 * 设备 A 往 {@code /v1/devices/B/datas} 发一帧,数据就落到 B 名下。消息到了 mqs 已经无从判断
 * 是谁发的 —— 只有持有会话的接入层知道"这一帧的作者是谁"。
 *
 * <h3>不会误伤网关</h3>
 * 网关代子设备上报时,topic 用的是<b>网关自己</b>的标识,子设备在 payload 的
 * {@code devices[].deviceId} 里枚举(见 {@code TopoDeviceDataReportParam});下行给子设备同样
 * 走网关 topic(见 {@code DeviceCommandServiceImpl#generateResponseTopic},子设备取 gatewayId)。
 * 所以平台 topic 的设备段恒等于连接设备本身。
 *
 * <h3>非平台形状的 topic 放行</h3>
 * 厂商私有 topic 与无 topic 兜底({@code #})没有设备段可校验,交给 mqs 的前置转换脚本 ——
 * 脚本里的 deviceId 来自平台注入的会话上下文,不由设备自述,不构成越权面。
 *
 * <h3>与 MQTT 的差异(有意为之)</h3>
 * MQTT 的完整 ACL 由 BifroMQ 插件按 {@code aclRuleListResult} 规则匹配,且<b>没配规则即拒绝</b>。
 * 本类只做归属校验、不做规则匹配:照搬"没规则就拒"会把所有没配 ACL 的存量 WS 设备直接挡死。
 * 规则级对齐是后续项,这里先把跨设备写入这个实际可利用的口子堵上。
 *
 * @author mqttsnet
 */
@UtilityClass
public class WsTopicOwnership {

    /**
     * 平台标准上行 topic 形状 {@code /{version}/devices/{deviceId}/...},捕获组 1 是设备标识。
     * <p>与 mqs 各 {@code TopicHandler#topicPattern} 的前缀口径一致(datas / commandResponse / topo/*)。
     */
    private static final Pattern PLATFORM_TOPIC = Pattern.compile("^/[^/]+/devices/([^/]+)/.+$");

    /**
     * 取出 topic 声称的设备标识。
     *
     * @param topic 设备上报的 topic
     * @return 平台形状 topic 返回其中的设备段;厂商私有 / 兜底 topic 返回 empty
     */
    public Optional<String> claimedDevice(String topic) {
        if (StrUtil.isBlank(topic)) {
            return Optional.empty();
        }
        Matcher matcher = PLATFORM_TOPIC.matcher(topic);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /**
     * 判断本次上行是否允许。
     *
     * @param deviceIdentification 本连接认证通过的设备标识
     * @param topic                设备上报的 topic
     * @return 允许返 {@code true};越权、或平台 topic 但会话缺设备标识(保守拒绝)返 {@code false}
     */
    public boolean allows(String deviceIdentification, String topic) {
        Optional<String> claimed = claimedDevice(topic);
        if (claimed.isEmpty()) {
            return true;
        }
        // 认证成功必定回填 deviceInfoResult(见 link buildSuccessResult),空值属平台异常 → 保守拒绝
        return StrUtil.isNotBlank(deviceIdentification) && deviceIdentification.equals(claimed.get());
    }
}
