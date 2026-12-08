package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * 把产品物模型同时暴露成 MCP 资源。
 *
 * <p><b>与 {@code get_thing_model} 工具的分工不是二选一。</b>工具是「模型自己决定要查」，
 * 资源是「客户端按 URI 去读」——后者可以被缓存、可以由用户主动挂进上下文，
 * 而不必每次都由模型花一轮对话去调用。物模型可达 8200 字符量级，是所有返回里最大的一个，
 * 同一个产品在一次排查里往往要看好几次，做成资源就只传一次。
 *
 * <p><b>取数复用 {@link ThingModelTool}，不另写一份。</b>租户校验、服务数上限、
 * 字段裁剪都在那里；资源这层只负责从 URI 里取出产品标识，再把结果序列化成 JSON。
 * 各写一份的话，两条路会慢慢给出不一样的物模型，而这种偏差没有任何报错。
 *
 * <p>URI 形如 {@code thinglinks://product/{productIdentification}/thing-model}。
 * 模板匹配由 SDK 的 {@code McpUriTemplateManagerFactory} 完成，本类只需声明模板。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Slf4j
@RequiredArgsConstructor
public class McpThingModelResource {

    /** 与工具同源，改这里必须同步改 SKILL 的调度层说明 */
    public static final String URI_TEMPLATE = "thinglinks://product/{productIdentification}/thing-model";

    private static final String MIME_TYPE = "application/json";

    private final McpJsonMapper mcpJsonMapper;

    private final ThingModelTool thingModelTool;

    /** 打包成 SDK 要的注册单元。读处理器绑到本实例的 {@link #read}，取数因此与工具同源 */
    public io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncResourceTemplateSpecification specification() {
        return new io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncResourceTemplateSpecification(
                template(), (context, request) -> read(request));
    }

    public McpSchema.ResourceTemplate template() {
        return new McpSchema.ResourceTemplate(
                URI_TEMPLATE,
                "产品物模型",
                """
                        某个产品的服务、属性与命令定义:属性编码、数据类型、单位、量程,以及可下发的命令。

                        判断「阈值配得对不对」「上报的值是否越限」都要以这里的 unit 与 min/max 为准 ——
                        规则里的阈值是人配的,物模型才是平台对这个属性的定义。

                        内容与 get_thing_model 工具完全一致。工具适合模型临时查一次;
                        这个资源适合把某个产品的定义挂进上下文,一次排查里反复引用而不重复传输。""",
                MIME_TYPE,
                null);
    }

    /**
     * 按 URI 读取。
     *
     * <p>失败时抛异常而不是回空内容:资源读不到与「这个产品没有物模型」是两件事,
     * 回一个空 JSON 会让调用方以为产品确实没配服务。
     */
    /**
     * 物模型资源归设备域：同一份数据，{@code get_thing_model} 走工具面、本资源走资源面，
     * 两个出口的作用域必须一致，否则关掉工具面等于没关。
     *
     * <p>抽成方法是给清单侧复用的——读取拒绝而清单仍列出来，模型只会反复去试。
     */
    static boolean allowedBy(String grantedScope) {
        return McpScope.allows(grantedScope, McpScope.IOT_DEVICE);
    }

    public McpSchema.ReadResourceResult read(McpSchema.ReadResourceRequest request) {
        String productIdentification = extractProductIdentification(request.uri());
        // 资源是工具之外的第二条读取通路：同一份物模型，get_thing_model 走工具面、
        // 这里走资源面。只在工具面判作用域等于留了一道并行的门，而这条路能直达业务层
        if (!allowedBy(McpToolAdapter.grantedScope())) {
            throw BizException.wrap("当前接入凭证的作用域不包含「"
                    + McpScope.LABELS.getOrDefault(McpScope.IOT_DEVICE, McpScope.IOT_DEVICE)
                    + "」这一项（作用域码 " + McpScope.IOT_DEVICE
                    + "），这是凭证配置而不是账号权限问题，请到控制台为该凭证勾选后重连。");
        }
        try {
            String json = mcpJsonMapper.writeValueAsString(
                    thingModelTool.getThingModel(productIdentification));
            log.info("[ai-mcp] readResource uri={} chars={}", request.uri(), json.length());
            return new McpSchema.ReadResourceResult(
                    List.of(new McpSchema.TextResourceContents(request.uri(), MIME_TYPE, json)));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("[ai-mcp] 读取物模型资源失败 uri={}", request.uri(), e);
            throw BizException.wrap("读取物模型资源失败: " + e.getMessage());
        }
    }

    /**
     * 从 URI 里取出产品标识。
     *
     * <p>不依赖 SDK 传参:模板匹配后 SDK 给的是原始 uri,这里按固定前后缀取中段。
     * 取不到时明确报错而不是回空串——空串会一路走到下游,变成一次「产品不存在」,
     * 排查时看不出真正的原因是 URI 写错了。
     */
    static String extractProductIdentification(String uri) {
        String prefix = "thinglinks://product/";
        String suffix = "/thing-model";
        if (uri == null || !uri.startsWith(prefix) || !uri.endsWith(suffix)) {
            throw BizException.wrap("物模型资源的 URI 格式应为 " + URI_TEMPLATE + "，实际收到: " + uri);
        }
        String productIdentification = uri.substring(prefix.length(), uri.length() - suffix.length());
        if (StrUtil.isBlank(productIdentification)) {
            throw BizException.wrap("物模型资源的 URI 里没有产品标识: " + uri);
        }
        return productIdentification;
    }
}
