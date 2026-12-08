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
 * <p>
 * 产品物模型
 * </p>
 * 属性上的 {@code datatype / unit / min / max / step / enumlist / method} 是模型判断
 * 「某个取值是否荒谬」的唯一依据，缺了它们任何数值诊断都退化成猜测，所以这几个字段不裁。
 * 裁掉的是内部主键（{@code productId} / {@code serviceId}）、{@code appId}、
 * {@code createdOrgId} 与 {@code icon} 这类对判断无用的字段。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ThingModelResultVO", description = "产品物模型")
public class ThingModelResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "产品名称")
    private String productName;

    @Schema(description = "厂商名称")
    private String manufacturerName;

    @Schema(description = "型号")
    private String model;

    @Schema(description = "设备类型")
    private String deviceType;

    @Schema(description = "协议类型")
    private String protocolType;

    @Schema(description = "数据格式")
    private String dataFormat;

    @Schema(description = "当前生效的版本号")
    private String activeVersionNo;

    @Schema(description = "服务数量")
    private Integer serviceCount;

    @Schema(description = "属性总数，跨全部服务")
    private Integer propertyCount;

    @Schema(description = "服务清单是否因数量上限被截断；为 true 时不可断定某属性不存在")
    private Boolean truncated;

    @Schema(description = "服务清单")
    private List<Service> services;

    /**
     * 物模型中的一个服务
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ThingModelResultVO.Service", description = "服务")
    public static class Service implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "服务编码，规则条件里的 serviceCode 与此对应")
        private String serviceCode;

        @Schema(description = "服务名称")
        private String serviceName;

        @Schema(description = "服务类型")
        private String serviceType;

        @Schema(description = "服务状态")
        private Integer serviceStatus;

        @Schema(description = "服务描述")
        private String description;

        @Schema(description = "属性清单")
        private List<Property> properties;

        @Schema(description = "命令清单")
        private List<Command> commands;
    }

    /**
     * 服务下的一个属性
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ThingModelResultVO.Property", description = "属性")
    public static class Property implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码，规则条件里的 field 与此对应")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        @Schema(description = "数据类型：string / int / decimal / DateTime / jsonObject / bool")
        private String datatype;

        @Schema(description = "单位，判断阈值量纲是否匹配的依据")
        private String unit;

        @Schema(description = "最小值")
        private String min;

        @Schema(description = "最大值")
        private String max;

        @Schema(description = "步长")
        private String step;

        @Schema(description = "最大长度")
        private String maxlength;

        @Schema(description = "枚举取值清单")
        private String enumlist;

        @Schema(description = "读写方式，不含 R 表示只写，不能作为触发条件")
        private String method;

        @Schema(description = "是否必填")
        private String required;

        @Schema(description = "属性描述")
        private String description;
    }

    /**
     * 服务下的一个命令。只列出命令有哪些，不含下发能力
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ThingModelResultVO.Command", description = "命令")
    public static class Command implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "命令编码")
        private String commandCode;

        @Schema(description = "命令名称")
        private String commandName;

        @Schema(description = "命令描述")
        private String description;
    }
}
