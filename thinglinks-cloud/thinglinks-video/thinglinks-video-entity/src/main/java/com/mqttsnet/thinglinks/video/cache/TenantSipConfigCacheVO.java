package com.mqttsnet.thinglinks.video.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * 租户 SIP 配置 Redis 缓存 VO。
 * <p>
 * 存储在全局 Hash 中（参考 DictCacheKeyBuilder 模式），tenantId 在 value 里。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TenantSipConfigCacheVO implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属租户 ID */
    private Long tenantId;
    /** 列租户与数据权限上下文使用的创建组织 ID */
    private Long createdOrgId;
    /** SIP 服务器编号（设备端 GB28181 配置里的「SIP 服务器编号」值，20 位数字） */
    private String sipId;
    /** SIP 域（SIP 服务器编号前 10 位） */
    private String sipDomain;
    /** SIP 认证密码 */
    private String sipPassword;
    /** 是否默认 */
    private Integer isDefault;
    /** 注册有效期 */
    private Integer registerInterval;
    /** 配置名称 */
    private String configName;
    /** 注册来源IP白名单，留空表示不启用 */
    private String ipWhitelist;
    /** 是否允许设备自动建档（0=否/1=是），为空按允许处理 */
    private Integer allowDeviceAutoRegister;

    /** 自动建档设备的通道数上限，为空取默认值 */
    private Integer autoRegisterChannelLimit;
}
