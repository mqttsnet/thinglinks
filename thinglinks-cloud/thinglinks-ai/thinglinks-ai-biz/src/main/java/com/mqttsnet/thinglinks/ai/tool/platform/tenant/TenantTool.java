package com.mqttsnet.thinglinks.ai.tool.platform.tenant;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyTenantResultVO;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.stream.Stream;

/**
 * 企业信息查询。取数走 {@link DefTenantFacade#findSelf}，底层为 {@code /inner/defTenant/self}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantTool {

    private final DefTenantFacade defTenantFacade;

    /**
     * 查询当前凭证绑定的企业。
     *
     * <p>一把凭证绑一个租户，租户由 {@link ContextUtil} 给出，不接受调用方传参。
     */
    public MyTenantResultVO currentTenant() {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        R<DefTenantMcpResultVO> result = defTenantFacade.findSelf(tenantId);
        // 上游不可用与"查不到"必须区分：都回退成空对象的话，模型会当作企业不存在
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("企业信息服务");
        }
        DefTenantMcpResultVO tenant = result.getData();
        ArgumentAssert.notNull(tenant, "未找到当前企业信息");

        LocalDateTime expirationTime = tenant.getExpirationTime();
        return MyTenantResultVO.builder()
                .tenantId(tenant.getId())
                .code(tenant.getCode())
                .name(tenant.getName())
                .abbreviation(tenant.getAbbreviation())
                .contactPerson(tenant.getContactPerson())
                .contactPhone(tenant.getContactPhone())
                .contactEmail(tenant.getContactEmail())
                .location(joinLocation(tenant))
                .address(tenant.getAddress())
                .registerType(tenant.getRegisterType())
                .connectType(tenant.getConnectType())
                .enabled(tenant.getState())
                .status(tenant.getStatus())
                .expirationTime(expirationTime)
                .expired(expirationTime != null && expirationTime.isBefore(LocalDateTime.now()))
                .daysUntilExpiration(daysUntil(expirationTime))
                .describe(tenant.getDescribe())
                .build();
    }

    private String joinLocation(DefTenantMcpResultVO tenant) {
        String location = Stream.of(tenant.getProvinceName(), tenant.getCityName(), tenant.getDistrictName())
                .filter(StrUtil::isNotBlank)
                .reduce("", String::concat);
        return StrUtil.isBlank(location) ? null : location;
    }

    private Long daysUntil(LocalDateTime expirationTime) {
        return expirationTime == null ? null : Duration.between(LocalDateTime.now(), expirationTime).toDays();
    }
}
