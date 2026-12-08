package com.mqttsnet.thinglinks.video.service.device;

/**
 * Description:
 * 主动拉流设备（ONVIF / RTSP）的存活探测。
 *
 * <p>实现在 biz-protocol（要用 SOAP 客户端与 RTSP 探测器），定时入口在 video-server，
 * 后者不依赖 biz-protocol，所以在这里开一个窄接口把两边接起来。
 *
 * <p>为什么需要它：这两类设备不注册也不发心跳，
 * {@code DeviceKeepaliveTimeoutServiceImpl} 按 {@code isActiveStream} 整类跳过它们，
 * 而建档时它们被直接置为在线。若没有本探测，就没有任何一条路径能把它们改回离线——
 * 设备拔网线、断电、换 IP，页面上依旧是绿的。
 *
 * <p>定律是<b>豁免谁，谁就必须自带存活来源</b>。往 {@code isActiveStream} 里加协议时，
 * 必须同时给它一种探测手段，否则只是把新协议也变成一排永远在线的假绿点。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
public interface ActiveStreamLivenessProbeService {

    /**
     * 探测当前租户下所有主动拉流设备，并按需翻转在线状态。
     *
     * @return 本轮的探测与处理计数
     */
    LivenessProbeSummary probeCurrentTenant();

    /**
     * 一轮探测的结果计数。
     *
     * @param probed        实际发出探测的设备数（缺地址、无探测手段的不计）
     * @param alive         有回应的设备数
     * @param unreachable   一个字节都没回来的设备数
     * @param markedOnline  本轮由离线翻为在线的设备数
     * @param markedOffline 本轮由在线翻为离线的设备数
     */
    record LivenessProbeSummary(int probed, int alive, int unreachable,
                                int markedOnline, int markedOffline) {

        /** 没有可探测设备时的空结果。 */
        public static LivenessProbeSummary empty() {
            return new LivenessProbeSummary(0, 0, 0, 0, 0);
        }

        /** 本轮是否有状态翻转，用于决定要不要打日志。 */
        public boolean hasTransition() {
            return markedOnline > 0 || markedOffline > 0;
        }
    }
}
