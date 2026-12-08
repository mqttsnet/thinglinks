package com.mqttsnet.thinglinks.video.jt1078.codec;

/**
 * Description:
 * JT/T 808 报文的字节级规则：标识位、转义、校验码与 BCD 编解码。
 *
 * <p>这些规则是纯函数，不依赖任何运行期状态，因此集中在一处并单独覆盖测试。
 * 全部按 JT/T 808-2019 第 4 章实现。
 *
 * <p><b>转义与校验的先后顺序不可颠倒</b>：
 * 发送时先算校验码再转义，接收时先反转义再校验。
 * 顺序写反时大部分报文仍能通过（因为多数字节不含 0x7d/0x7e），
 * 只在报文恰好含这两个字节时才失败，是典型的偶发性错误。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class Jt808Codec {

    /** 报文首尾标识位。 */
    public static final byte FLAG = 0x7e;

    /** 转义引导字节。 */
    private static final byte ESCAPE = 0x7d;

    private static final byte ESCAPE_7D = 0x01;
    private static final byte ESCAPE_7E = 0x02;

    private Jt808Codec() {
    }

    /**
     * 计算校验码：从起始位置起逐字节异或。
     *
     * <p>标准规定校验范围是「消息头首字节到校验码前一字节」，
     * 不含首尾标识位，也不含校验码自身。
     *
     * @param data   数据
     * @param offset 起始下标（含）
     * @param length 参与计算的字节数
     * @return 校验码
     */
    public static byte checksum(byte[] data, int offset, int length) {
        byte sum = 0;
        for (int i = offset; i < offset + length; i++) {
            sum ^= data[i];
        }
        return sum;
    }

    /**
     * 转义：{@code 0x7d -> 0x7d 0x01}，{@code 0x7e -> 0x7d 0x02}。
     *
     * <p>只对消息体与校验码转义，首尾标识位不参与——调用方需在转义后再补标识位。
     *
     * @param raw 未转义数据
     * @return 转义后的数据；无需转义时返回原数组的副本
     */
    public static byte[] escape(byte[] raw) {
        int extra = 0;
        for (byte b : raw) {
            if (b == ESCAPE || b == FLAG) {
                extra++;
            }
        }
        if (extra == 0) {
            return raw.clone();
        }
        byte[] out = new byte[raw.length + extra];
        int j = 0;
        for (byte b : raw) {
            if (b == ESCAPE) {
                out[j++] = ESCAPE;
                out[j++] = ESCAPE_7D;
            } else if (b == FLAG) {
                out[j++] = ESCAPE;
                out[j++] = ESCAPE_7E;
            } else {
                out[j++] = b;
            }
        }
        return out;
    }

    /**
     * 反转义：{@code 0x7d 0x01 -> 0x7d}，{@code 0x7d 0x02 -> 0x7e}。
     *
     * <p>遇到 {@code 0x7d} 后跟非 {@code 0x01/0x02} 的字节，说明报文已损坏。
     * 此处按标准的严格解读抛出异常，而不是静默保留原字节——
     * 静默容忍会把损坏的报文伪装成合法报文，导致后续按错误的长度切分。
     *
     * @param escaped 转义后的数据
     * @return 原始数据
     * @throws Jt808DecodeException 转义序列非法
     */
    public static byte[] unescape(byte[] escaped) {
        byte[] out = new byte[escaped.length];
        int j = 0;
        for (int i = 0; i < escaped.length; i++) {
            byte b = escaped[i];
            if (b != ESCAPE) {
                out[j++] = b;
                continue;
            }
            if (i + 1 >= escaped.length) {
                throw new Jt808DecodeException("转义序列在报文末尾被截断");
            }
            byte next = escaped[++i];
            if (next == ESCAPE_7D) {
                out[j++] = ESCAPE;
            } else if (next == ESCAPE_7E) {
                out[j++] = FLAG;
            } else {
                throw new Jt808DecodeException(
                        String.format("非法转义序列 0x7d 0x%02x", next));
            }
        }
        byte[] trimmed = new byte[j];
        System.arraycopy(out, 0, trimmed, 0, j);
        return trimmed;
    }

    /**
     * 将数字串编为 BCD 码，左侧补 0 至指定长度。
     *
     * <p>终端手机号在 2019 版是 BCD[10]，2013 版是 BCD[6]。
     *
     * @param digits 数字串，只允许 0-9
     * @param length 目标字节数
     * @return BCD 字节
     * @throws IllegalArgumentException 含非数字字符，或长度超出目标容量
     */
    public static byte[] toBcd(String digits, int length) {
        if (digits == null) {
            digits = "";
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException("BCD 只接受数字，实际含字符: " + c);
            }
        }
        int capacity = length * 2;
        if (digits.length() > capacity) {
            throw new IllegalArgumentException(
                    String.format("数字串长度 %d 超出 BCD[%d] 容量 %d", digits.length(), length, capacity));
        }
        String padded = "0".repeat(capacity - digits.length()) + digits;
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) {
            int high = padded.charAt(i * 2) - '0';
            int low = padded.charAt(i * 2 + 1) - '0';
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }

    /**
     * 解 BCD 码为数字串，并去掉左侧补位的 0。
     *
     * <p>全 0 的 BCD 解出空串而不是 "0"——终端手机号不会是 0，
     * 空串能让上层的空值校验直接命中。
     *
     * @param bcd    BCD 字节
     * @param offset 起始下标
     * @param length 字节数
     * @return 数字串
     */
    public static String fromBcd(byte[] bcd, int offset, int length) {
        StringBuilder sb = new StringBuilder(length * 2);
        for (int i = offset; i < offset + length; i++) {
            sb.append((char) ('0' + ((bcd[i] >> 4) & 0x0f)));
            sb.append((char) ('0' + (bcd[i] & 0x0f)));
        }
        int start = 0;
        while (start < sb.length() - 1 && sb.charAt(start) == '0') {
            start++;
        }
        String result = sb.substring(start);
        return "0".equals(result) ? "" : result;
    }
}
