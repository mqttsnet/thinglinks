package com.mqttsnet.thinglinks.ai.tool.catalog;

import java.util.Map;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;

import lombok.extern.slf4j.Slf4j;

/**
 * 工具执行的统一收口：序列化结果，异常转成 {@link ToolResult#error()} 而不是抛出。
 *
 * <p>抛出去会变成协议层错误，模型只看到一句「工具调用失败」，无从判断是参数问题、
 * 权限问题还是上游不可用；带上原因回给它，才有可能自行调整或如实告诉用户。
 *
 * <p><b>按异常类型分流，不要一律套「工具名 执行失败」。</b>例如这样一条：
 * {@code query_timeseries 执行失败: 查询设备时序数据失败: 该产品有 4 个服务，请把下列服务列给用户……}
 * ——每一层都往前面加了一句自己的「失败」，真正能指导下一步的那半句被挤到句尾。
 * 业务异常与参数异常的 message 本身就是写给调用方看的，原样返回；
 * 只有非预期异常才需要加框，并明确告诉模型「重试同样的参数没有意义」，
 * 否则它会拿一模一样的入参连试几轮。
 *
 * <p>本类原是 {@code ai.mcp.ToolSpecs#call}。分流与度量与协议无关，
 * 因此随能力层留下；把结果包成协议报文的那半截去了 MCP 适配层。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@Slf4j
public final class ToolInvoker {

    private ToolInvoker() {
    }

    @SuppressWarnings("unchecked")
    public static ToolResult invoke(ObjectMapper objectMapper, String toolName,
                                    Map<String, Object> arguments, Supplier<Object> action) {
        // 每次调用都留一条：验收「模型有没有选对工具」时，这是唯一的客观证据，
        // 模型自己的复述不算数。入参只会是 days/limit 这类查询条件，身份一律服务端注入，
        // 不会有敏感值，可以整个打出来。
        log.info("[ai-tool] call tool={} arguments={}", toolName, arguments);
        long startedAt = System.nanoTime();
        try {
            // 序列化后再读回 Map，是为了让下游校验器看到的形状与线上报文完全一致
            // （日期已按平台格式变成字符串）。文本一并保留，供不支持结构化输出的出口。
            String json = objectMapper.writeValueAsString(action.get());
            done(toolName, startedAt, "ok", json.length(), null);
            return ToolResult.ok(json, objectMapper.readValue(json, Map.class));
        } catch (ArgumentException e) {
            // 入参本身不合法，改参数重试就能过。归类说清楚，模型才不会以为是数据没有
            done(toolName, startedAt, "bad_argument", 0, e.getMessage());
            return ToolResult.failed("参数有误：" + e.getMessage());
        } catch (BaseUncheckedException e) {
            // 下游超时/熔断与业务原因要传达相反的下一步：前者只能稍后重试，后者换个问法还有希望。
            // 归到同一类的话，下游卡死会被记成「模型该换个问法」，故障就被藏起来了
            boolean unavailable =
                    e.getCode() == BusinessExceptionCode.AI_TOOL_DOWNSTREAM_UNAVAILABLE.getCode();
            done(toolName, startedAt, unavailable ? "unavailable" : "business", 0, e.getMessage());
            return ToolResult.failed(e.getMessage());
        } catch (Exception e) {
            log.error("[ai-tool] 工具执行失败 tool={}", toolName, e);
            done(toolName, startedAt, "failure", 0, e.getMessage());
            return ToolResult.failed(toolName + " 执行失败：" + e.getMessage()
                    + "。这不是参数问题，改参数重试没有意义，请如实告诉用户该功能暂时不可用");
        }
    }

    /**
     * 每次调用的收尾度量：耗时、返回体积、归类。
     *
     * <p>光有入参日志答不了运营上最常问的三件事——哪个工具慢、哪个工具在吃模型的上下文、
     * 模型最常踩哪一类错误。这三件都得靠<b>连续的分布</b>而不是某一次的抓包，
     * 所以必须由服务自己逐次记下来。排查设备详情那 1.8 秒时，ai 侧完全是黑盒，
     * 只能去 link 的日志里倒推，就是因为缺这一行。
     *
     * <p>{@code chars} 记的是序列化后的长度，也就是模型实际要读进上下文的量。
     * 物模型、设备影子这类工具单次上千 token，没有度量就不知道该裁哪个字段。
     *
     * <p>{@code outcome} 与 {@link #invoke} 的异常分流一一对应：{@code ok} /
     * {@code bad_argument}（模型改参数能过）/ {@code business}（业务原因，消息本身是下一步）/
     * {@code unavailable}（下游超时或熔断，只能稍后重试）/ {@code failure}（非预期，重试无用）。
     * 按它分组就能看出某个工具是不是入参说明写得不清楚——模型反复踩 {@code bad_argument}
     * 就是信号；而 {@code unavailable} 集中出现指向的是下游而不是工具本身。
     */
    private static void done(String toolName, long startedAt, String outcome, int chars, String reason) {
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000L;
        if (reason == null) {
            log.info("[ai-tool] done tool={} elapsed={}ms outcome={} chars={}",
                    toolName, elapsedMillis, outcome, chars);
        } else {
            log.info("[ai-tool] done tool={} elapsed={}ms outcome={} reason={}",
                    toolName, elapsedMillis, outcome, reason);
        }
    }
}
