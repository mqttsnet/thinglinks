package com.mqttsnet.thinglinks.sop.vo.update;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 修改 Torna 应用token 的入参
 * 应用名称由后端按 token 从 Torna 回填,不接受前端传入
 * </p>
 *
 * @author mqttsnet
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Accessors(chain = true)
@Schema(description = "修改文档应用token")
public class SopDocAppTokenVO implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "应用id")
    @NotNull(message = "请填写应用id")
    private Long id;

    @Schema(description = "Torna应用token")
    @NotEmpty(message = "请填写Torna应用token")
    @Size(max = 64, message = "Torna应用token长度不能超过{max}")
    private String token;
}
