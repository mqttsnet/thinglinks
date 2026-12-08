package com.mqttsnet.thinglinks.video.vo.save.onvif;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * ONVIF 局域网扫描请求。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@Data
@Accessors(chain = true)
@Schema(description = "ONVIF 扫描请求")
public class OnvifDiscoverSaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "扫描超时秒数，建议 3-5")
    @Min(value = 1, message = "扫描超时秒数不能小于 1")
    @Max(value = 30, message = "扫描超时秒数不能大于 30")
    private Integer timeoutSeconds = 4;
}
