package com.mqttsnet.thinglinks.protocol.vo.param;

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
 * 物模型查询(model/query)请求体。
 *
 * <p>两个标识都可缺省 ── 全缺省即"给我我自己绑定版本的物模型",边缘最常用的调用形态。
 * 显式传入时云侧必须做归属校验(设备自身产品,或其子设备的产品),否则同租户内任意设备
 * 可枚举任意产品的完整物模型定义。
 *
 * @author mqttsnet
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Builder
@Schema(title = "ProductModelQueryParam", description = "物模型查询请求")
public class ProductModelQueryParam implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 产品标识。缺省取发起设备自身的产品。
     */
    @Schema(description = "产品标识(缺省=发起设备自身的产品)")
    private String productIdentification;

    /**
     * 版本序号。缺省取发起设备的 boundProductVersionNo ── 必须是绑定版本而非产品激活版本,
     * 否则灰度 / 影子范围内的设备会拿到尚未对其生效的新模型。
     */
    @Schema(description = "版本序号(缺省=发起设备绑定的产品版本)")
    private String versionNo;

    /**
     * 只要这几个服务。空或不传返回全部服务。
     */
    @Schema(description = "只返回这些服务编码;空=全部")
    private List<String> serviceCodes;

    /**
     * 分片续拉游标(服务下标,从 0 起)。见响应体 hasMore。
     */
    @Schema(description = "分片续拉游标(服务下标,从0起)")
    private Integer serviceOffset;
}
