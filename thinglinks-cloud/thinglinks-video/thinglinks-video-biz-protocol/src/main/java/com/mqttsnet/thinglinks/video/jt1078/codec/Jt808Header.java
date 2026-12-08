package com.mqttsnet.thinglinks.video.jt1078.codec;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Description:
 * JT/T 808 消息头。
 *
 * <p>同时支持 2013 与 2019 两个版本——两版的头结构不同，
 * 由消息体属性的 bit14「版本标识」区分：
 *
 * <table border="1">
 *   <caption>两版消息头差异</caption>
 *   <tr><th>字段</th><th>2013 版</th><th>2019 版</th></tr>
 *   <tr><td>协议版本号</td><td>无</td><td>1 字节</td></tr>
 *   <tr><td>终端手机号</td><td>BCD[6]</td><td>BCD[10]</td></tr>
 *   <tr><td>头长度（不分包）</td><td>12 字节</td><td>17 字节</td></tr>
 * </table>
 *
 * <p>现网两版终端并存，因此解码时必须按位判版本，不能假定其一。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Jt808Header {

    /** 消息体属性中「版本标识」位，置 1 表示 2019 版。 */
    public static final int VERSION_FLAG_BIT = 1 << 14;

    /** 消息体属性中「分包」位。 */
    public static final int SUBPACKAGE_FLAG_BIT = 1 << 13;

    /** 消息体长度占用的低 10 位掩码。 */
    public static final int BODY_LENGTH_MASK = 0x03ff;

    /** 消息 ID，取值见 {@link Jt808MessageId}。 */
    private int messageId;

    /** 消息体长度，取自消息体属性低 10 位，最大 1023。 */
    private int bodyLength;

    /** 数据加密方式，取自消息体属性 bit10-12，0 表示不加密。 */
    private int encryptType;

    /** 是否分包。 */
    @Builder.Default
    private boolean subpackage = false;

    /** 是否 2019 版消息头。 */
    @Builder.Default
    private boolean version2019 = true;

    /** 协议版本号，仅 2019 版存在。 */
    @Builder.Default
    private int protocolVersion = 1;

    /** 终端手机号（SIM 卡号），BCD 解出后的数字串。 */
    private String simNumber;

    /** 消息流水号。 */
    private int serialNo;

    /** 分包总数，非分包时为 0。 */
    @Builder.Default
    private int totalPackets = 0;

    /** 包序号，从 1 开始，非分包时为 0。 */
    @Builder.Default
    private int packetIndex = 0;

    /**
     * 计算消息头占用的字节数。
     *
     * @return 头长度
     */
    public int headerLength() {
        int base = version2019 ? 17 : 12;
        return subpackage ? base + 4 : base;
    }

    /**
     * 组装消息体属性字段。
     *
     * @return 消息体属性
     */
    public int buildBodyProperty() {
        int property = bodyLength & BODY_LENGTH_MASK;
        property |= (encryptType & 0x07) << 10;
        if (subpackage) {
            property |= SUBPACKAGE_FLAG_BIT;
        }
        if (version2019) {
            property |= VERSION_FLAG_BIT;
        }
        return property;
    }
}
