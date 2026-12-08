package com.mqttsnet.thinglinks.video.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * JT/T 1078 终端手机号 → 租户 全局索引的缓存值。
 * <p>
 * 只放路由需要的最小信息：车载终端注册时平台还没切库，这里多存一个字段就多一份要维护的副本，
 * 设备档案本身在切到租户库之后照常能查。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Jt1078TenantIndexCacheVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 终端手机号（设备档案里的 device_identification） */
    private String simNumber;

    /** 所属租户 ID，决定切到哪个租户库 */
    private Long tenantId;

    /** 创建组织 ID，随缓存原样携带，只用于写入审计 */
    private Long createdOrgId;
}
