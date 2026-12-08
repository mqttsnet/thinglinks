package com.mqttsnet.thinglinks.converter;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceCommandResultVO;

/**
 * Description:
 * 设备命令历史 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>命令报文按长度截断：一条下发报文可能很长，几十条历史拼起来足以把模型的上下文占满，
 * 而诊断「发过什么命令、成没成功」通常看开头就够。截断时置 {@code contentTruncated}，
 * 不让「看到的就是全部」这个误解成立。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class DeviceCommandMcpConverter {

    /** 命令报文保留长度 */
    private static final int MAX_CONTENT_LENGTH = 500;

    private DeviceCommandMcpConverter() {
    }

    public static DeviceCommandMcpResultVO toMcp(DeviceCommandResultVO command) {
        if (command == null) {
            return null;
        }
        String content = command.getContent();
        boolean truncated = content != null && content.length() > MAX_CONTENT_LENGTH;
        return DeviceCommandMcpResultVO.builder()
                .deviceIdentification(command.getDeviceIdentification())
                .commandIdentification(command.getCommandIdentification())
                .commandType(command.getCommandType())
                .commandTypeDesc(code(command.getCommandType()))
                .status(command.getStatus())
                .statusDesc(code(command.getStatus()))
                .content(truncated ? StrUtil.subPre(content, MAX_CONTENT_LENGTH) : content)
                .contentTruncated(truncated)
                .createdTime(command.getCreatedTime())
                .updatedTime(command.getUpdatedTime())
                .remark(command.getRemark())
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
