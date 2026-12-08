package com.mqttsnet.thinglinks.video.enumeration.device;

/**
 * Description:
 * 主动拉流设备存活探测的结论。
 *
 * <p>「在线」的判据是<b>设备用本协议作了应答</b>，而不是「有字节回来」。
 * ONVIF 的 401 / SOAP Fault、RTSP 的 Digest 挑战，都说明设备本身处理过报文，只是凭据或权限有问题，
 * 把这种情况判成离线，会在换过密码的设备上造成整片误杀。
 * 反过来，代理、端口映射、内网穿透这类中间层在设备不在时也会回字节（502、404 页面），
 * 那不是设备在说话，必须判不可达，否则设备永远显示在线。
 *
 * <p>第三态留给「探不了」：缺地址、协议没有对应探测手段、被中断。探不了就不作判断——
 * 把「我探不了」当成「它不在了」，同样会造成误判。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
public enum LivenessProbeResult {

    /** 设备用本协议作了应答（含认证失败、协议层报错）：活着。 */
    ALIVE,

    /** 连接被拒、超时、DNS 失败，或回来的不是本协议的应答：不可达。 */
    UNREACHABLE,

    /** 前置条件不满足，本轮不作判断，也不累计失败。 */
    SKIPPED
}
