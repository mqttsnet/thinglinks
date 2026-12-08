package com.mqttsnet.thinglinks.video.jt1078.codec;

/**
 * Description:
 * 终端注册消息 0x0100 的消息体。
 *
 * <p>2013 与 2019 两版的字段宽度不同，解析时必须按消息头的版本标识选择：
 *
 * <table border="1">
 *   <caption>两版字段宽度</caption>
 *   <tr><th>字段</th><th>2013 版</th><th>2019 版</th></tr>
 *   <tr><td>制造商 ID</td><td>5 字节</td><td>11 字节</td></tr>
 *   <tr><td>终端型号</td><td>20 字节</td><td>30 字节</td></tr>
 *   <tr><td>终端 ID</td><td>7 字节</td><td>30 字节</td></tr>
 * </table>
 *
 * <p>宽度取错时后续字段整体错位，解出的厂商名与型号会变成乱码，
 * 但注册流程本身仍可能走通——因此不能只看「终端上线了」就认为解析正确。
 *
 * @param provinceId   省域 ID
 * @param cityId       市县域 ID
 * @param manufacturer 制造商 ID
 * @param model        终端型号
 * @param terminalId   终端 ID
 * @param plateColor   车牌颜色，0 表示未上牌
 * @param plateNumber  车辆标识（车牌号）
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public record Jt808RegisterBody(
        int provinceId,
        int cityId,
        String manufacturer,
        String model,
        String terminalId,
        int plateColor,
        String plateNumber) {

    /**
     * 解析注册消息体。
     *
     * @param body        消息体字节
     * @param version2019 是否 2019 版
     * @return 解析结果
     * @throws Jt808DecodeException 消息体长度不足
     */
    public static Jt808RegisterBody parse(byte[] body, boolean version2019) {
        int manufacturerLen = version2019 ? 11 : 5;
        int modelLen = version2019 ? 30 : 20;
        int terminalIdLen = version2019 ? 30 : 7;
        int fixedLen = 2 + 2 + manufacturerLen + modelLen + terminalIdLen + 1;
        if (body.length < fixedLen) {
            throw new Jt808DecodeException(String.format(
                    "注册消息体长度不足，期望至少 %d 实际 %d（版本=%s）",
                    fixedLen, body.length, version2019 ? "2019" : "2013"));
        }
        int idx = 0;
        int provinceId = readWord(body, idx);
        idx += 2;
        int cityId = readWord(body, idx);
        idx += 2;
        String manufacturer = readString(body, idx, manufacturerLen);
        idx += manufacturerLen;
        String model = readString(body, idx, modelLen);
        idx += modelLen;
        String terminalId = readString(body, idx, terminalIdLen);
        idx += terminalIdLen;
        int plateColor = body[idx] & 0xff;
        idx += 1;
        String plateNumber = readString(body, idx, body.length - idx);
        return new Jt808RegisterBody(provinceId, cityId, manufacturer, model,
                terminalId, plateColor, plateNumber);
    }

    private static int readWord(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    /**
     * 读定长字符串并去掉尾部填充。
     *
     * <p>标准规定不足位补 0x00，但现网终端也有补空格的，两者都要去掉。
     */
    private static String readString(byte[] data, int offset, int length) {
        if (length <= 0) {
            return "";
        }
        int end = offset + length;
        while (end > offset && (data[end - 1] == 0x00 || data[end - 1] == 0x20)) {
            end--;
        }
        return new String(data, offset, end - offset, Jt808Message.CHARSET).trim();
    }
}
