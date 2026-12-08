package com.mqttsnet.thinglinks.video.vo.save.onvif;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * ONVIF Profile 查询请求。
 * 走请求体而不是 query，是为了不让 ONVIF 账号密码进访问日志。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@Data
@Accessors(chain = true)
@Schema(description = "ONVIF Profile 查询请求")
public class OnvifProfileQuerySaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备 SOAP 端点", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "设备 SOAP 端点不能为空")
    private String xaddr;

    @Schema(description = "ONVIF 用户名")
    private String username;

    @Schema(description = "ONVIF 密码")
    private String password;
}
