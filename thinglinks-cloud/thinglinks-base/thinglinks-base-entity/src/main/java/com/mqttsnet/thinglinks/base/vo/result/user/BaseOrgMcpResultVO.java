package com.mqttsnet.thinglinks.base.vo.result.user;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 组织架构 MCP 出参
 * </p>
 * 一个组织一行，扁平返回并带 {@code parentId} 与 {@code treeGrade}，由调用方按需还原层级。
 *
 * <p>不返回嵌套 children：组织树套进 JSON 后模型很难稳定读取，而 parentId 足够它自己拼。
 *
 * <p>{@code treePath} 也不返回：那是形如 {@code ,1,2,3,} 的内部路径串，
 * 对回答「这个部门属于哪个单位」没有帮助，模型按 parentId 逐级找更可靠。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseOrgMcpResultVO", description = "组织架构 MCP 出参")
public class BaseOrgMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "组织ID，可作为 list_employees 的 orgId 入参筛这个组织的人")
    private Long orgId;

    @Schema(description = "组织名称")
    private String name;

    @Schema(description = "简称")
    private String shortName;

    @Schema(description = "组织类型编码，筛选与回传用；取值与含义随租户字典配置，以同结构里的 typeDesc 为准，不要按编码自行推断")
    private String type;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.ORG_TYPE)
    @Schema(description = "组织类型，已回显为中文名称")
    private String typeDesc;

    @Schema(description = "父组织ID；为空或 0 表示顶层")
    private Long parentId;

    @Schema(description = "层级，从 1 开始")
    private Integer treeGrade;

    @Schema(description = "是否启用")
    private Boolean state;

    /**
     * 组织下的员工数。由调用方一次性批量统计后回填，没有员工的组织给 0 而不是 null——
     * 「空部门」是有意义的结论（比如按它筛人会得到空结果）
     */
    @Schema(description = "组织下的员工数；0 表示这个组织没有人")
    private Long employeeCount;

    @Schema(description = "备注")
    private String remarks;
}
