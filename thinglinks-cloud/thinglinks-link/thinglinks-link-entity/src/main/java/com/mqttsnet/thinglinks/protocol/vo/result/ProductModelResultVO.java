package com.mqttsnet.thinglinks.protocol.vo.result;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 物模型对外投影 ── 下发给设备的产品物模型结构。
 *
 * <p>刻意不直接复用 {@code ProductModelCacheVO} 作为出参:那棵树上挂着一批不该出网的内部字段。
 * 其中 {@code tenantId} 当前确实带值(缓存回源时显式写入);各层 {@code createdOrgId}
 * 与 {@code templateId} / {@code productId} / {@code serviceId} / {@code commandId}
 * 当前因版本快照树不存这些字段而恒为 null,挡的是结构风险 ── 详见
 * {@code ProductModelProtocolConverter} 的类注释。
 *
 * <p>也不能给 {@code ProductModelCacheVO} 加 {@code @JsonIgnore} 来遮蔽 ── 该类同时是
 * Redis 缓存值的序列化结构,遮蔽会把字段从缓存值里一并抹掉。
 *
 * <p>防止两棵树结构漂移靠反射字段覆盖测试,不靠复用类,见
 * {@code ProductModelResultVOFieldCoverageTest}:新增物模型字段却忘了同步本投影时测试会失败。
 *
 * @author mqttsnet
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Builder
@Schema(title = "ProductModelResultVO", description = "下发给设备的产品物模型")
public class ProductModelResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "应用ID")
    private String appId;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "产品名称")
    private String productName;

    @Schema(description = "产品类型")
    private Integer productType;

    @Schema(description = "厂商ID")
    private String manufacturerId;

    @Schema(description = "厂商名称")
    private String manufacturerName;

    @Schema(description = "产品型号")
    private String model;

    @Schema(description = "数据格式")
    private String dataFormat;

    @Schema(description = "设备类型")
    private String deviceType;

    @Schema(description = "协议类型")
    private String protocolType;

    @Schema(description = "版本序号(快照内冗余,与响应体 versionNo 一致)")
    private String activeVersionNo;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "产品描述")
    private String remark;

    /**
     * 服务列表。分片返回时只含本片的服务,全量与否看响应体的 hasMore。
     */
    @Schema(description = "产品模型服务(分片时只含本片)")
    private List<ServiceItem> services;

    /**
     * 物模型服务。
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    @Schema(title = "ServiceItem", description = "物模型服务")
    public static class ServiceItem implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "服务编码")
        private String serviceCode;

        @Schema(description = "服务名称")
        private String serviceName;

        @Schema(description = "服务类型")
        private String serviceType;

        @Schema(description = "状态(0启用 1停用)")
        private Integer serviceStatus;

        @Schema(description = "服务描述")
        private String description;

        @Schema(description = "备注")
        private String remark;

        @Schema(description = "服务属性")
        private List<PropertyItem> properties;

        @Schema(description = "服务命令")
        private List<CommandItem> commands;

        /**
         * 物模型属性。
         */
        @Data
        @NoArgsConstructor
        @AllArgsConstructor
        @Accessors(chain = true)
        @Builder
        @Schema(title = "PropertyItem", description = "物模型属性")
        public static class PropertyItem implements Serializable {

            @Serial
            private static final long serialVersionUID = 1L;

            @Schema(description = "属性编码")
            private String propertyCode;

            @Schema(description = "属性名称")
            private String propertyName;

            @Schema(description = "数据类型:string / int / decimal / DateTime / jsonObject")
            private String datatype;

            @Schema(description = "属性描述")
            private String description;

            @Schema(description = "枚举值")
            private String enumlist;

            @Schema(description = "最大值")
            private String max;

            @Schema(description = "字符串长度")
            private String maxlength;

            @Schema(description = "访问模式:R / RW / RE / RWE")
            private String method;

            @Schema(description = "最小值")
            private String min;

            @Schema(description = "是否必填(0非必填 1必填)")
            private String required;

            @Schema(description = "步长")
            private String step;

            @Schema(description = "单位")
            private String unit;

            @Schema(description = "图标")
            private String icon;

            @Schema(description = "备注")
            private String remark;
        }

        /**
         * 物模型命令。
         */
        @Data
        @NoArgsConstructor
        @AllArgsConstructor
        @Accessors(chain = true)
        @Builder
        @Schema(title = "CommandItem", description = "物模型命令")
        public static class CommandItem implements Serializable {

            @Serial
            private static final long serialVersionUID = 1L;

            @Schema(description = "命令编码")
            private String commandCode;

            @Schema(description = "命令名称")
            private String commandName;

            @Schema(description = "命令描述")
            private String description;

            @Schema(description = "备注")
            private String remark;

            @Schema(description = "命令请求参数")
            private List<ParameterItem> requests;

            @Schema(description = "命令响应参数")
            private List<ParameterItem> responses;

            /**
             * 命令参数 ── 请求与响应共用。
             *
             * <p>去掉内部字段后 {@code ProductCommandRequestParamVO} 与
             * {@code ProductCommandResponseParamVO} 剩余字段完全一致,故共用一个投影类型;
             * 若将来两者分化,字段覆盖测试会先失败,再拆成两个类型。
             */
            @Data
            @NoArgsConstructor
            @AllArgsConstructor
            @Accessors(chain = true)
            @Builder
            @Schema(title = "ParameterItem", description = "物模型命令参数")
            public static class ParameterItem implements Serializable {

                @Serial
                private static final long serialVersionUID = 1L;

                @Schema(description = "参数编码")
                private String parameterCode;

                @Schema(description = "参数名称")
                private String parameterName;

                @Schema(description = "参数描述")
                private String parameterDescription;

                @Schema(description = "数据类型:string / int / decimal")
                private String datatype;

                @Schema(description = "枚举值")
                private String enumlist;

                @Schema(description = "最大值")
                private String max;

                @Schema(description = "字符串长度")
                private String maxlength;

                @Schema(description = "最小值")
                private String min;

                @Schema(description = "是否必填(0非必填 1必填)")
                private String required;

                @Schema(description = "步长")
                private String step;

                @Schema(description = "单位")
                private String unit;

                @Schema(description = "备注")
                private String remark;
            }
        }
    }
}
