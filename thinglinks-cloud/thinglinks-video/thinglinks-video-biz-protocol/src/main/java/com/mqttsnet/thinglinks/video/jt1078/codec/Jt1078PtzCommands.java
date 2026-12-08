package com.mqttsnet.thinglinks.video.jt1078.codec;

/**
 * Description:
 * JT/T 1078 云台控制指令（0x9301–0x9306）的消息体编码。
 *
 * <p>标准只定义到 0x9306，一共六条：旋转、调焦、光圈、雨刷、红外补光、变倍。
 * 除旋转外，其余五条的消息体都是「逻辑通道号 + 一个参数字节」，形状一致。
 *
 * <p>旋转指令的方向只有四个正交方向，<b>没有斜向</b>。国标那边 LEFT_UP 这类方向是把
 * 左右分量与上下分量分开编码的，1078 编不出来——调用方传斜向必须在上层挡掉，
 * 不能私自丢掉一个分量：镜头只往左不往上，用户会以为是设备卡了。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public final class Jt1078PtzCommands {

    /** 旋转方向：停止 */
    public static final byte ROTATE_STOP = 0x00;
    /** 旋转方向：上 */
    public static final byte ROTATE_UP = 0x01;
    /** 旋转方向：下 */
    public static final byte ROTATE_DOWN = 0x02;
    /** 旋转方向：左 */
    public static final byte ROTATE_LEFT = 0x03;
    /** 旋转方向：右 */
    public static final byte ROTATE_RIGHT = 0x04;

    /** 调焦：调远（focus far）；同时也是光圈调大、变倍放大的取值 */
    public static final byte ADJUST_INCREASE = 0x00;
    /** 调焦：调近（focus near）；同时也是光圈调小、变倍缩小的取值 */
    public static final byte ADJUST_DECREASE = 0x01;

    /** 开关类指令：关 */
    public static final byte SWITCH_OFF = 0x00;
    /** 开关类指令：开 */
    public static final byte SWITCH_ON = 0x01;

    private Jt1078PtzCommands() {
    }

    /**
     * 云台旋转 0x9301。
     *
     * @param channelNo 逻辑通道号
     * @param direction 方向，取 {@code ROTATE_*}
     * @param speed     速度 0-255
     * @return 消息体
     */
    public static byte[] rotate(int channelNo, byte direction, int speed) {
        return new byte[]{(byte) (channelNo & 0xff), direction, (byte) (speed & 0xff)};
    }

    /**
     * 通道号 + 单参数的云台指令体（调焦 / 光圈 / 雨刷 / 红外 / 变倍共用）。
     *
     * @param channelNo 逻辑通道号
     * @param parameter 参数字节
     * @return 消息体
     */
    public static byte[] singleParameter(int channelNo, byte parameter) {
        return new byte[]{(byte) (channelNo & 0xff), parameter};
    }
}
