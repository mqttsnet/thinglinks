package com.mqttsnet.thinglinks.base.converter;

import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgResultVO;

import java.util.Map;
import java.util.Optional;

/**
 * Description:
 * 组织架构 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code treePath} 与 {@code createdBy} 刻意不带出来：前者是形如 {@code ,1,2,3,}
 * 的内部路径串，模型按 parentId 逐级找更可靠；后者是创建人ID，对回答组织架构没有帮助。
 *
 * <p>源 {@code BaseOrgResultVO} 实现了 {@code EchoVO}，字典回显会写进 {@code echoMap}
 * 而<b>保留原字段</b>，所以这里另立 {@code typeDesc} 装原始码，由 {@code @Echo} 就地替换。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class BaseOrgMcpConverter {

    private BaseOrgMcpConverter() {
    }

    /**
     * @param org            组织
     * @param employeeCounts 组织id到员工数的映射，缺失即视为空组织
     */
    public static BaseOrgMcpResultVO toMcp(BaseOrgResultVO org, Map<Long, Long> employeeCounts) {
        if (org == null) {
            return null;
        }
        return BaseOrgMcpResultVO.builder()
                .orgId(org.getId())
                .name(org.getName())
                .shortName(org.getShortName())
                .type(org.getType())
                .typeDesc(org.getType())
                .parentId(org.getParentId())
                .treeGrade(org.getTreeGrade())
                .state(org.getState())
                // 查不到成员就是 0：空部门是有意义的结论，不该留 null 让模型以为「没查到」
                .employeeCount(Optional.ofNullable(employeeCounts)
                        .map(counts -> counts.get(org.getId()))
                        .orElse(0L))
                .remarks(org.getRemarks())
                .build();
    }
}
