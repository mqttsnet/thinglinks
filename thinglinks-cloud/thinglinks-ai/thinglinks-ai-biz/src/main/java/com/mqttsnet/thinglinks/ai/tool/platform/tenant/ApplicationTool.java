package com.mqttsnet.thinglinks.ai.tool.platform.tenant;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyApplicationsResultVO;
import com.mqttsnet.thinglinks.system.facade.DefApplicationFacade;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 已开通应用查询。取数走 {@link DefApplicationFacade#listSelf}，
 * 底层为 {@code /inner/defApplication/listSelf}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationTool {

    /**
     * 返回条数上限。租户开通的应用通常个位数，此处只作兜底
     */
    private static final int MAX_ITEMS = 100;

    private final DefApplicationFacade defApplicationFacade;

    public MyApplicationsResultVO currentApplications() {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        R<List<DefApplicationMcpResultVO>> result = defApplicationFacade.listSelf(tenantId);
        // 空列表与"上游不可用"在模型眼里完全一样，必须区分
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("应用信息服务");
        }
        List<DefApplicationMcpResultVO> apps = result.getData() == null
                ? Collections.emptyList() : result.getData();

        int total = apps.size();
        boolean truncated = total > MAX_ITEMS;
        LocalDateTime now = LocalDateTime.now();

        List<MyApplicationsResultVO.Item> items = apps.stream()
                .limit(MAX_ITEMS)
                .map(app -> MyApplicationsResultVO.Item.builder()
                        .applicationId(app.getId())
                        .name(app.getName())
                        .version(app.getVersion())
                        .type(app.getType())
                        .introduce(app.getIntroduce())
                        .isGeneral(app.getIsGeneral())
                        .expirationTime(app.getExpirationTime())
                        .expired(app.getExpirationTime() != null && app.getExpirationTime().isBefore(now))
                        .state(app.getState())
                        .build())
                .toList();

        log.info("[ai-mcp] currentApplications tenantId={} total={} truncated={}", tenantId, total, truncated);

        return MyApplicationsResultVO.builder()
                .total(total)
                .truncated(truncated)
                .applications(items)
                .build();
    }
}
