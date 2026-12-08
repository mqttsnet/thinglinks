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
 * 当前身份的权限配置自检结果
 * </p>
 * 报的是「这个组合会导致什么后果」，不是「配错了」——多数判据命中的都是常规配置。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyAccessAuditResultVO", description = "权限自检结果")
public class MyAccessAuditResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "角色数量")
    private Integer roleCount;

    @Schema(description = "权限码数量")
    private Integer permissionCount;

    @Schema(description = "是否未归属任何组织")
    private Boolean withoutOrg;

    /**
     * 权限码被截断时本次自检看到的不是全量，结论要打折扣
     */
    @Schema(description = "本次自检依据的数据是否完整；为 false 时结论可能不全")
    private Boolean auditComplete;

    @Schema(description = "命中的判据，为空表示未发现已知的配置隐患")
    private List<Finding> findings;

    /**
     * 单条判据
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MyAccessAuditResultVO.Finding", description = "自检发现")
    public static class Finding implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "判据编码")
        private String code;

        @Schema(description = "严重程度：HIGH 需要处理，MEDIUM 建议确认，INFO 仅告知")
        private String severity;

        @Schema(description = "判据名称")
        private String title;

        @Schema(description = "检出依据，即触发该判据的实际配置")
        private String evidence;

        @Schema(description = "后果，说明这个组合会导致什么")
        private String impact;

        @Schema(description = "处理建议")
        private String suggestion;
    }
}
