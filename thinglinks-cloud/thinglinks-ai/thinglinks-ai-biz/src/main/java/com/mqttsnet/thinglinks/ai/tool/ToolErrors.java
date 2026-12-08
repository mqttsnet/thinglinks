package com.mqttsnet.thinglinks.ai.tool;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;

/**
 * 工具抛错的统一构造入口。
 *
 * <p>存在的理由是<b>归类</b>而不是省字数：{@code ToolInvoker}（{@code tool.catalog} 包下）
 * 按异常类型给每次调用打点，下游超时如果只是 {@code BizException.wrap("规则服务暂时不可用")}，
 * 就会和"设备不存在""要先选服务"这类业务原因落进同一个分支，统计上分不开。
 * 而这两类要传达给模型的下一步动作是相反的——业务原因该换个问法，不可用只能稍后重试。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public final class ToolErrors {

    private ToolErrors() {
    }

    /**
     * 下游服务不可用（超时或熔断降级），本次取数没跑成。
     *
     * <p>只用于确实没拿到结果的情况。下游正常答复"查不到"不属于此列——
     * 那是业务原因，模型换个条件还有希望。
     *
     * @param service 具体是哪个下游，如「规则服务」「设备服务」，会拼进给模型的话术与日志
     * @return 带 {@link BusinessExceptionCode#AI_TOOL_DOWNSTREAM_UNAVAILABLE} 编码的异常
     */
    public static BizException downstreamUnavailable(String service) {
        return BizException.wrap(BusinessExceptionCode.AI_TOOL_DOWNSTREAM_UNAVAILABLE.getCode(),
                BusinessExceptionCode.AI_TOOL_DOWNSTREAM_UNAVAILABLE.format(service));
    }
}
