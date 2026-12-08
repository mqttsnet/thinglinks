package com.mqttsnet.thinglinks.system.converter;

import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationResultVO;

import java.util.List;

/**
 * Description:
 * 应用 MCP 出参转换器
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 * {@code appKey} / {@code appSecret} 绝不可出现在返回值中。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class DefApplicationMcpConverter {

    private DefApplicationMcpConverter() {
    }

    public static List<DefApplicationMcpResultVO> toSelfList(List<DefApplicationResultVO> applications) {
        if (applications == null) {
            return List.of();
        }
        return applications.stream()
                .map(app -> DefApplicationMcpResultVO.builder()
                        .id(app.getId())
                        .name(app.getName())
                        .version(app.getVersion())
                        .type(app.getType())
                        .introduce(app.getIntroduce())
                        .remark(app.getRemark())
                        .isGeneral(app.getIsGeneral())
                        .expirationTime(app.getExpirationTime())
                        .state(app.getState())
                        .build())
                .toList();
    }
}
