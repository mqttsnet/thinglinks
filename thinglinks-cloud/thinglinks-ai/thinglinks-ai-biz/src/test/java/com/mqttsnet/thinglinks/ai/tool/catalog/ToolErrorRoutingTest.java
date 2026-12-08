package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具报错要按异常类型分流，不能一律套「工具名 执行失败」。
 *
 * <p>例如这样一条：
 * {@code query_timeseries 执行失败: 查询设备时序数据失败: 该产品有 4 个服务，请把下列服务列给用户……}
 * ——service、controller、tool、收口四层各自加了一句「失败」，
 * 真正能指导下一步的那半句被挤到最后。模型读前半句就开始复述「查询失败」，
 * 用户永远等不到那个「你要看哪个服务」的追问。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class ToolErrorRoutingTest {

    /**
     * 直接调 {@link ToolInvoker#invoke}。
     *
     * <p>这段历史值得留着：{@code call} 最早是 {@code McpServerConfiguration} 的私有方法，
     * 测试只能靠反射够到，签名一变就退化成运行期报错。收口逻辑先随分组挪进 {@code ToolSpecs}，
     * 又随模块拆分落到与协议无关的 {@link ToolInvoker}——<b>分流与度量本来就和用哪个协议出去无关</b>，
     * 因此这些用例现在同时守着 MCP 面与控制台聊天台。
     */
    private static String call(Supplier<Object> action) {
        ToolResult result = ToolInvoker.invoke(ToolJson.create(), "query_timeseries", Map.of(), action);
        assertTrue(result.error(), "报错必须置 error，否则模型当成正常结果读");
        return result.text();
    }

    /**
     * 这条是本用例的由来：业务异常的 message 已经是写给调用方的完整指引，
     * 再套一层工具名前缀，最有用的那句就不在开头了。
     */
    @Test
    void 业务异常原样返回不再套工具名前缀() {
        String message = call(() -> {
            throw BizException.wrap("该产品有 4 个服务，无法替用户判断要查哪一个。"
                    + "请把下列服务列给用户、问清楚要看哪个，再带上对应的 serviceCode 重新查询。"
                    + "可选服务: env(环境监测), power(供电)");
        });

        assertTrue(message.startsWith("该产品有 4 个服务"),
                () -> "最有用的一句被前缀挤到了后面，实际：" + message);
        assertFalse(message.contains("query_timeseries 执行失败"),
                () -> "又套上了工具名前缀，实际：" + message);
        assertTrue(message.contains("env(环境监测)"), () -> "实际：" + message);
    }

    /** 参数问题要说成参数问题——不然模型会以为是「没有数据」，转头告诉用户查不到 */
    @Test
    void 参数异常归类为参数有误() {
        String message = call(() -> {
            throw new ArgumentException("单次最多对比 20 台设备，当前 21 台，请分批对比");
        });

        assertTrue(message.startsWith("参数有误："), () -> "实际：" + message);
        assertTrue(message.contains("请分批对比"),
                () -> "下一步动作被吞了，模型只能原样重试，实际：" + message);
    }

    /**
     * 度量行很容易在后续改动里被顺手删掉，而它一没就等于整个 ai 侧重新变回黑盒。
     * 这里把四种 outcome 都钉住：日志本身断言不了，就断言产生它的分支仍然各走各的。
     */
    @Test
    void 四种结果分类互不混淆() {
        assertTrue(call(() -> {
            throw new ArgumentException("参数不对");
        }).startsWith("参数有误："), "bad_argument 归类丢了");

        assertFalse(call(() -> {
            throw BizException.wrap("设备不在你的数据范围内");
        }).startsWith("参数有误："), "business 被误判成 bad_argument");

        assertTrue(call(() -> {
            throw new IllegalStateException("boom");
        }).contains("重试没有意义"), "failure 归类丢了");
    }

    /**
     * 下游不可用与业务原因给模型的下一步是相反的：前者只能稍后重试，后者换个问法还有希望。
     * 归类靠的是异常里的编码而不是消息文本——文本一改就失效的话，这条用例会立刻发现。
     */
    @Test
    void 下游不可用带着专用编码而不是普通业务异常() {
        BizException unavailable = ToolErrors.downstreamUnavailable("规则服务");

        assertEquals(BusinessExceptionCode.AI_TOOL_DOWNSTREAM_UNAVAILABLE.getCode(),
                unavailable.getCode(),
                "编码没带上，call() 就分不出 unavailable，超时会混进业务原因的统计里");
        assertTrue(unavailable.getMessage().contains("规则服务"),
                () -> "话术里没有下游名称，排查时定位不到是谁挂了，实际：" + unavailable.getMessage());
        assertEquals("规则服务暂时不可用，请稍后重试", unavailable.getMessage());

        // 走完整链路：消息原样给模型，不套工具名前缀
        assertEquals("规则服务暂时不可用，请稍后重试", call(() -> {
            throw ToolErrors.downstreamUnavailable("规则服务");
        }));
    }

    /**
     * 非预期异常反过来<b>需要</b>加框：不点明「改参数没用」，
     * 模型会拿一模一样的入参连试几轮，把一次故障放大成好几次。
     */
    @Test
    void 非预期异常要点明重试无用() {
        String message = call(() -> {
            throw new IllegalStateException("connection pool exhausted");
        });

        assertTrue(message.contains("query_timeseries 执行失败"), () -> "实际：" + message);
        assertTrue(message.contains("connection pool exhausted"),
                () -> "原始原因被吞了，排查时无从下手，实际：" + message);
        assertTrue(message.contains("重试没有意义"),
                () -> "没告诉模型别重试，实际：" + message);
    }
}
