package com.mqttsnet.thinglinks.system.vo.result.tenant;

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
 * 账号自身信息，供本人查看
 * </p>
 * 白名单式裁剪：{@code password}、{@code salt}、{@code idCard} 与第三方绑定标识
 * （{@code wxOpenId} / {@code ddOpenId}）不在其中；手机号与邮箱由服务端脱敏后填入。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DefUserMcpResultVO", description = "账号自身信息")
public class DefUserMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "用户ID")
    private Long id;

    @Schema(description = "登录名")
    private String username;

    @Schema(description = "昵称")
    private String nickName;

    /**
     * 已脱敏
     */
    @Schema(description = "邮箱(脱敏)")
    private String email;

    /**
     * 已脱敏
     */
    @Schema(description = "手机号(脱敏)")
    private String mobile;

    @Schema(description = "性别")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Global.SEX)
    private String sex;

    @Schema(description = "民族")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Global.NATION)
    private String nation;

    @Schema(description = "学历")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Global.EDUCATION)
    private String education;

    @Schema(description = "是否启用")
    private Boolean state;

    @Schema(description = "上次登录时间")
    private LocalDateTime lastLoginTime;

    /**
     * 与 passwordErrorLastTime 一起回答「我为什么被锁了」
     */
    @Schema(description = "密码连续错误次数")
    private Integer passwordErrorNum;

    @Schema(description = "最近一次密码错误时间")
    private LocalDateTime passwordErrorLastTime;

    @Schema(description = "密码过期时间，为空表示不过期")
    private LocalDateTime passwordExpireTime;

    /**
     * {@code @Echo} 字段的回显结果，key 为字段名，value 为字典标签
     */
    @Schema(description = "回显数据")
    private java.util.Map<String, Object> echoMap;
}
