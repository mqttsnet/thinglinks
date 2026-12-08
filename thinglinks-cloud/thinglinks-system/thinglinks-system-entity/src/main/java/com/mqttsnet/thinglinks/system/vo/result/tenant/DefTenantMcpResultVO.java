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
 * 租户自身信息，供当前成员查看
 * </p>
 * 白名单式裁剪：只列出可对外的字段。{@code creditCode}（统一社会信用代码）、
 * {@code reviewComments}（审核意见）、{@code createdName} 不在其中；
 * 联系电话与邮箱由服务端脱敏后填入。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DefTenantMcpResultVO", description = "租户自身信息")
public class DefTenantMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "租户ID")
    private Long id;

    @Schema(description = "租户编码")
    private String code;

    @Schema(description = "企业名称")
    private String name;

    @Schema(description = "企业简称")
    private String abbreviation;

    @Schema(description = "联系人")
    private String contactPerson;

    /**
     * 已脱敏，形如 138****1234
     */
    @Schema(description = "联系电话(脱敏)")
    private String contactPhone;

    /**
     * 已脱敏，形如 t****@example.com
     */
    @Schema(description = "联系邮箱(脱敏)")
    private String contactEmail;

    @Schema(description = "省")
    private String provinceName;

    @Schema(description = "市")
    private String cityName;

    @Schema(description = "区县")
    private String districtName;

    @Schema(description = "详细地址")
    private String address;

    @Schema(description = "注册方式")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.DefTenantRegisterTypeEnum)
    private String registerType;

    @Schema(description = "接入类型")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.TenantConnectTypeEnum)
    private String connectType;

    @Schema(description = "分类")
    private String classify;

    @Schema(description = "是否启用")
    private Boolean state;

    @Schema(description = "状态")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.DefTenantStatusEnum)
    private String status;

    /**
     * 过期后全体成员登录被拒，控制台不显眼，是本 VO 最有价值的字段
     */
    @Schema(description = "到期时间，为空表示不过期")
    private LocalDateTime expirationTime;

    @Schema(description = "描述")
    private String describe;

    /**
     * {@code @Echo} 字段的回显结果，key 为字段名，value 为字典标签
     */
    @Schema(description = "回显数据")
    private java.util.Map<String, Object> echoMap;
}
