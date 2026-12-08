package com.mqttsnet.thinglinks.ota.vo.result;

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
import java.time.LocalDateTime;

/**
 * <p>
 * OTA 升级包 MCP 出参
 * </p>
 * 回答「这个产品能升到哪些版本」。
 *
 * <p><b>刻意不返回 fileLocation</b>：那是升级包的内部存储位置。模型拿到它既不能用来诊断，
 * 又可能当成可下载链接复述给用户。
 *
 * <p>{@code status} 决定这个包能不能真的用于升级：非启用状态的包即便版本更高也升不上去，
 * 所以回答「能升到哪个版本」时必须连状态一起看。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaPackageMcpResultVO", description = "OTA 升级包 MCP 出参")
public class OtaPackageMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "升级包ID")
    private Long packageId;

    @Schema(description = "升级包名称")
    private String packageName;

    @Schema(description = "升级包类型编码")
    private Integer packageType;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_PACKAGES_TYPE)
    @Schema(description = "升级包类型，已回显为中文名称")
    private String packageTypeDesc;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "版本号")
    private String version;

    @Schema(description = "对应的产品版本号")
    private String productVersionNo;

    @Schema(description = "升级包状态编码")
    private Integer status;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_PACKAGES_STATUS)
    @Schema(description = "升级包状态，已回显为中文名称")
    private String statusDesc;

    @Schema(description = "升级包描述")
    private String description;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;
}
