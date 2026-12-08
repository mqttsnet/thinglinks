package com.mqttsnet.thinglinks.ai.vo.result;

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
 * 当前账号信息
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyAccountResultVO", description = "当前账号信息")
public class MyAccountResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "用户ID")
    private Long userId;

    @Schema(description = "登录名")
    private String username;

    @Schema(description = "昵称")
    private String nickName;

    @Schema(description = "邮箱(脱敏)")
    private String email;

    @Schema(description = "手机号(脱敏)")
    private String mobile;

    @Schema(description = "性别，已回显为中文名称")
    private String sex;

    @Schema(description = "账号是否启用")
    private Boolean enabled;

    @Schema(description = "上次登录时间")
    private LocalDateTime lastLoginTime;

    @Schema(description = "密码连续错误次数")
    private Integer passwordErrorNum;

    @Schema(description = "最近一次密码错误时间")
    private LocalDateTime passwordErrorLastTime;

    @Schema(description = "密码过期时间，为空表示不过期")
    private LocalDateTime passwordExpireTime;

    /**
     * 由服务端按密码过期时间算好，避免模型自行比较日期
     */
    @Schema(description = "密码是否已过期")
    private Boolean passwordExpired;
}
