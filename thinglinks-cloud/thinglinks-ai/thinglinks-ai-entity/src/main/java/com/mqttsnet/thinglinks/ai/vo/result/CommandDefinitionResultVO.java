package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 一条下发命令的完整参数规格。
 *
 * <p>与 {@code get_thing_model} 的分工：那个回答"这个产品能下发哪些命令"（只到命令名），
 * 这个回答"某条命令怎么填"（每个参数的类型、取值范围、是否必填）。
 * 参数规格没有并进物模型，是因为物模型返回已经上千 token，
 * 把每条命令的参数全展开会让它翻几倍——而排查时通常只关心其中一条。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "CommandDefinitionResultVO", description = "命令参数定义")
public class CommandDefinitionResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "服务编码")
    private String serviceCode;

    @Schema(description = "服务名称")
    private String serviceName;

    @Schema(description = "命令编码")
    private String commandCode;

    @Schema(description = "命令名称")
    private String commandName;

    @Schema(description = "命令说明。平台里常在这里写协议细节（对应哪个指令字、数据怎么编码），排查下发失败时值得读")
    private String description;

    @Schema(description = "下发时要填的参数。空表示这条命令不带参数")
    private List<Parameter> requests;

    @Schema(description = "设备回复里会带的字段。空表示平台没有定义回复结构，"
            + "<b>不代表设备不回复</b>——只是没在物模型里声明")
    private List<Parameter> responses;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "Parameter", description = "命令参数")
    public static class Parameter implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "参数编码，下发时的字段名")
        private String parameterCode;

        @Schema(description = "参数名称")
        private String parameterName;

        @Schema(description = "参数说明")
        private String parameterDescription;

        @Schema(description = "数据类型")
        private String datatype;

        @Schema(description = "是否必填")
        private String required;

        @Schema(description = "枚举取值清单，仅枚举型参数有值")
        private String enumlist;

        @Schema(description = "最小值")
        private String min;

        @Schema(description = "最大值")
        private String max;

        @Schema(description = "最大长度，仅字符串型参数有值")
        private String maxlength;

        @Schema(description = "步长")
        private String step;

        @Schema(description = "单位。<b>下发前要确认单位</b>——量纲对不上是下发被拒或设备行为异常的常见原因")
        private String unit;

        @Schema(description = "备注")
        private String remark;
    }
}
