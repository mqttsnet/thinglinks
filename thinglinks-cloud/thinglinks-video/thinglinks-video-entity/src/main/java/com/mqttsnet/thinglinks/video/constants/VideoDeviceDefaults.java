package com.mqttsnet.thinglinks.video.constants;

import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;

/**
 * 设备接入后由系统写实的运行参数默认值。
 *
 * <p>这些参数设备端不会通过 SIP 报上来：GB/T 28181 的 REGISTER 只带地址、传输协议和注册有效期，
 * 心跳节奏和收流方式都是平台侧的策略。留空的话有两处代价：设备详情页上是一片空白，用户得逐台手填；
 * 心跳超时判定只能落到服务端的硬编码兜底，页面显示的和实际判定用的对不上。
 *
 * <p>因此注册时一次性写实，并且写入值与判定值取自这里的同一份常量——两边一旦分叉，
 * 就会出现"页面写着 60 秒、实际按别的值判超时"这类查不出来的问题。
 *
 * @author mqttsnet
 */
public final class VideoDeviceDefaults {

    /** 心跳间隔（秒）。GB/T 28181-2016 建议的 Keepalive 周期。 */
    public static final int KEEPALIVE_INTERVAL_SECONDS = 60;

    /** 连续丢失多少次心跳判定离线。配合间隔即为超时窗口，默认 3 分钟。 */
    public static final int KEEPALIVE_TIMEOUT_COUNT = 3;

    /** 收流方式。UDP 是国标设备的默认收流方式，也是兼容性最好的一种。 */
    public static final String STREAM_MODE = StreamModeEnum.UDP.getValue();

    /**
     * 流媒体节点标识的"自动选择"占位值：设备注册时并不知道该由哪个节点收流，
     * 留到点播时按节点在线情况现选。
     *
     * <p>这个值不是任何一个真实节点的标识，任何按 mediaIdentification 查节点的地方
     * 都必须先把它排除掉，否则会拿着字面量 "auto" 去查表、查不到，
     * 报成"无可用的流媒体服务器"——新注册的设备全都点播不了。
     */
    public static final String MEDIA_IDENTIFICATION_AUTO = "auto";

    /**
     * 判断流媒体节点标识是否为"未指定"，即需要在点播时现选一个在线节点。
     *
     * <p>空值、空白、以及占位值 {@link #MEDIA_IDENTIFICATION_AUTO} 都算未指定。
     * 大小写与首尾空白都会归一——写成 {@code "AUTO"} 或 {@code " auto "} 同样成立，
     * 否则这些变体会被当成真实节点标识拿去查表，查不到就报"无可用的流媒体服务器"。
     *
     * @param mediaIdentification 待判定的节点标识，允许为 {@code null}
     * @return {@code true} 表示未指定，调用方应自行挑选在线节点
     */
    public static boolean isAutoMediaIdentification(String mediaIdentification) {
        return mediaIdentification == null
                || mediaIdentification.isBlank()
                || MEDIA_IDENTIFICATION_AUTO.equalsIgnoreCase(mediaIdentification.trim());
    }

    private VideoDeviceDefaults() {
    }
}
