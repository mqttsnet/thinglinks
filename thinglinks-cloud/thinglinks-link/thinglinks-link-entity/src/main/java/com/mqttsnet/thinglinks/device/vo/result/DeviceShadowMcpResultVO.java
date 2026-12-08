package com.mqttsnet.thinglinks.device.vo.result;

import com.mqttsnet.thinglinks.productservice.vo.result.ProductServiceResultVO;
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
 * 设备影子快照（MCP 专用）
 * </p>
 * 把「设备解析」与「影子取数」合成一次返回。
 *
 * <p><b>为什么不复用 {@code queryDeviceShadowByNorthbound}</b>：那个端点同时服务 openapi 的对外北向 API，
 * 往它上面加数据权限会改变对外接口的行为。而它本身也加不了——影子取数走
 * 「Redis 缓存 → TDengine」，缓存命中时一条 SQL 都不发，{@code DataScopeHelper} 没有 where 可拼。
 *
 * <p>所以这里自己先按 MyBatis 查一次设备（数据权限在这一步生效），再拿设备绑定的版本去取影子。
 * 顺带把调用方原本需要的两次远程调用合成一次。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceShadowMcpResultVO", description = "设备影子快照")
public class DeviceShadowMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "所属产品标识")
    private String productIdentification;

    @Schema(description = "所属产品名称")
    private String productName;

    /**
     * 本次解析所用的产品版本序号，取自<b>设备绑定版本</b>而非产品激活版本。
     * 灰度期间两者可能不同，用后者会读到一张这台设备根本没写过数据的表。
     */
    @Schema(description = "本次解析所用的产品版本序号，取自设备绑定版本")
    private String versionNo;

    /**
     * 服务与属性。沿用 {@link ProductServiceResultVO}：其 {@code echoList} 承载区间原始行，
     * 调用方已有的映射逻辑不必改。
     */
    @Schema(description = "服务清单，含属性取值与区间原始行")
    private List<ProductServiceResultVO> services;
}
