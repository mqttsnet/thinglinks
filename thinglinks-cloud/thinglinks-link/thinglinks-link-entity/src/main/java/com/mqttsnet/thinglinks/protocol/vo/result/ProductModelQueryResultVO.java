package com.mqttsnet.thinglinks.protocol.vo.result;

import java.io.Serial;
import java.io.Serializable;

import com.mqttsnet.thinglinks.protocol.enumeration.ProductModelQueryStatusEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 物模型查询(model/queryResponse)响应体。
 *
 * <p>物模型可能超过 broker 单消息上限,而超限报文会被 broker 静默丢弃 ── 设备侧表现为
 * "什么都没收到",极难排查。因此云侧按服务累加体积,超限即停并置 {@code hasMore=true},
 * 设备按 {@code serviceOffset + services.size()} 续拉。分片单位取"服务"而非字节,
 * 每一片都是结构完整的 JSON,设备侧收一片合一片,不需要拼接缓冲区。
 *
 * @author mqttsnet
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Builder
@Schema(title = "ProductModelQueryResultVO", description = "物模型查询响应")
public class ProductModelQueryResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 响应状态码,取值见 {@link ProductModelQueryStatusEnum}。非 0 时不带 model。
     */
    @Schema(description = "状态码:0成功 1无权 2快照不存在 3参数非法")
    private Integer statusCode;

    @Schema(description = "状态描述")
    private String statusDesc;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "版本序号(云侧最终解析出的绑定版本)")
    private String versionNo;

    /**
     * 过滤后的服务总数(serviceCodes 过滤生效后、分片之前的数量),供设备判断进度。
     */
    @Schema(description = "服务总数(过滤后、分片前)")
    private Integer serviceTotal;

    @Schema(description = "本片起始服务下标")
    private Integer serviceOffset;

    @Schema(description = "是否还有后续分片")
    private Boolean hasMore;

    /**
     * 物模型体。statusCode 非 0 时为 null。
     */
    @Schema(description = "物模型(失败时不返回)")
    private ProductModelResultVO model;

    /**
     * 构造失败响应 ── 失败一律不带 model,避免半截数据被设备当成有效模型。
     *
     * @param status                失败状态
     * @param productIdentification 产品标识(可能为空)
     * @param versionNo             版本序号(可能为空)
     * @return 失败响应
     */
    public static ProductModelQueryResultVO failure(ProductModelQueryStatusEnum status,
                                                    String productIdentification,
                                                    String versionNo) {
        return ProductModelQueryResultVO.builder()
            .statusCode(status.getValue())
            .statusDesc(status.getDesc())
            .productIdentification(productIdentification)
            .versionNo(versionNo)
            .build();
    }
}
