package com.mqttsnet.thinglinks.system.converter;

import cn.hutool.core.util.DesensitizedUtil;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;

/**
 * Description:
 * 企业 MCP 出参转换器
 *
 * <p>白名单裁剪与脱敏集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 * {@code creditCode}（统一社会信用代码）、{@code reviewComments}（审核意见）刻意不返回。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class DefTenantMcpConverter {

    private DefTenantMcpConverter() {
    }

    public static DefTenantMcpResultVO toSelf(DefTenant tenant) {
        if (tenant == null) {
            return null;
        }
        return DefTenantMcpResultVO.builder()
                .id(tenant.getId())
                .code(tenant.getCode())
                .name(tenant.getName())
                .abbreviation(tenant.getAbbreviation())
                .contactPerson(tenant.getContactPerson())
                .contactPhone(DesensitizedUtil.mobilePhone(tenant.getContactPhone()))
                .contactEmail(DesensitizedUtil.email(tenant.getContactEmail()))
                .provinceName(tenant.getProvinceName())
                .cityName(tenant.getCityName())
                .districtName(tenant.getDistrictName())
                .address(tenant.getAddress())
                .registerType(tenant.getRegisterType() == null ? null : tenant.getRegisterType().getCode())
                .connectType(tenant.getConnectType() == null ? null : tenant.getConnectType().getCode())
                .classify(tenant.getClassify())
                .state(tenant.getState())
                .status(tenant.getStatus())
                .expirationTime(tenant.getExpirationTime())
                .describe(tenant.getDescribe())
                .build();
    }
}
