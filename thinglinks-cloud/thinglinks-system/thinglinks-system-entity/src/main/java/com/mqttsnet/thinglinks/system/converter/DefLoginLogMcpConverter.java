package com.mqttsnet.thinglinks.system.converter;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.thinglinks.system.entity.system.DefLoginLog;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogMcpResultVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Description:
 * 登录日志 MCP 出参转换器
 *
 * <p>白名单裁剪集中在这里，Service 只负责取数、不掺出参形态。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class DefLoginLogMcpConverter {

    private DefLoginLogMcpConverter() {
    }

    /**
     * 把分页查询结果转成 MCP 出参
     *
     * @param page  分页结果，{@code total} 是时间窗内真实条数
     * @param since 时间窗起点
     * @return {@link DefLoginLogHistoryMcpResultVO} 登录记录清单
     */
    public static DefLoginLogHistoryMcpResultVO toHistory(IPage<DefLoginLog> page, LocalDateTime since) {
        List<DefLoginLogMcpResultVO> records = page.getRecords().stream()
                .map(DefLoginLogMcpConverter::toRecord)
                .toList();

        return DefLoginLogHistoryMcpResultVO.builder()
                .since(since)
                .total(page.getTotal())
                // 真实条数多于返回条数即为截断，调用方据此判断 records 不是全量
                .truncated(page.getTotal() > records.size())
                .records(records)
                .build();
    }

    /**
     * 单条记录。{@code ua} 不返回（浏览器与操作系统已单独成列），
     * {@code nickName} / {@code username} 不返回（查的就是本人）
     */
    private static DefLoginLogMcpResultVO toRecord(DefLoginLog log) {
        return DefLoginLogMcpResultVO.builder()
                .loginDate(log.getLoginDate())
                .createdTime(log.getCreatedTime())
                .requestIp(log.getRequestIp())
                .location(log.getLocation())
                .browser(log.getBrowser())
                .browserVersion(log.getBrowserVersion())
                .operatingSystem(log.getOperatingSystem())
                .status(log.getStatus())
                .description(log.getDescription())
                .build();
    }
}
