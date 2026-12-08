package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyLoginHistoryResultVO;
import com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 登录记录查询。取数走 {@link DefLoginLogFacade#findSelfHistory}，
 * 底层为 {@code /inner/defLoginLog/selfHistory}。
 *
 * <p>本服务第一个返回时间序列的能力。时间窗与条数的缺省值、上限都由 system 侧收口，
 * 这里只负责把模型给的参数原样传下去——上限在服务端而不是这里，
 * 才不会因为多一个调用方就多一份可以绕过的边界。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginHistoryTool {

    private final DefLoginLogFacade defLoginLogFacade;

    /**
     * @param days  回溯天数，可空，由服务端取缺省值
     * @param limit 返回条数上限，可空，同上
     */
    public MyLoginHistoryResultVO currentLoginHistory(Integer days, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        Long userId = ContextUtil.getUserId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notNull(userId, "无法获取当前用户");

        R<DefLoginLogHistoryMcpResultVO> result = defLoginLogFacade.findSelfHistory(tenantId, userId, days, limit);
        // 空清单与「上游不可用」在模型眼里完全一样，必须区分：
        // 后者会被当成「这段时间确实没登录过」说出去
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("登录日志服务");
        }
        DefLoginLogHistoryMcpResultVO data = result.getData();
        if (data == null) {
            throw BizException.wrap("登录日志服务未返回数据");
        }

        List<DefLoginLogMcpResultVO> source = data.getRecords() == null
                ? Collections.emptyList() : data.getRecords();
        List<MyLoginHistoryResultVO.Item> records = source.stream()
                .map(item -> MyLoginHistoryResultVO.Item.builder()
                        .loginDate(item.getLoginDate())
                        .createdTime(item.getCreatedTime())
                        .requestIp(item.getRequestIp())
                        .location(item.getLocation())
                        .browser(item.getBrowser())
                        .browserVersion(item.getBrowserVersion())
                        .operatingSystem(item.getOperatingSystem())
                        .status(item.getStatus())
                        .description(item.getDescription())
                        .build())
                .toList();

        log.info("[ai-mcp] currentLoginHistory tenantId={} userId={} since={} total={} truncated={}",
                tenantId, userId, data.getSince(), data.getTotal(), data.getTruncated());

        return MyLoginHistoryResultVO.builder()
                .since(data.getSince())
                .total(data.getTotal())
                .truncated(data.getTruncated())
                .records(records)
                .build();
    }
}
