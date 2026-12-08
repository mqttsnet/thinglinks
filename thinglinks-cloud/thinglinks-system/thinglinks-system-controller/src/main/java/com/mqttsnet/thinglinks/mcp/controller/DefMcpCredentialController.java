package com.mqttsnet.thinglinks.mcp.controller;

import com.mqttsnet.thinglinks.mcp.vo.result.McpScopeOptionResultVO;
import com.mqttsnet.thinglinks.common.constant.McpScope;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperSimpleController;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.properties.McpProperties;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.service.DefMcpCredentialService;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialCreateResultVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialDetailResultVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialResultVO;
import com.mqttsnet.thinglinks.mcp.vo.save.DefMcpCredentialSaveVO;
import com.mqttsnet.thinglinks.mcp.vo.update.DefMcpCredentialUpdateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.mqttsnet.thinglinks.common.constant.SwaggerConstants.DATA_TYPE_BOOLEAN;
import static com.mqttsnet.thinglinks.common.constant.SwaggerConstants.DATA_TYPE_LONG;

/**
 * <p>
 * 前端控制器
 * MCP接入凭证
 * </p>
 * 继承到 {@link SuperSimpleController} 为止，不用 SuperController：后者自带
 * {@code /{id}}、{@code /query}、{@code /page}、{@code /copy} 等按主键或条件直查的端点，
 * 均不做归属校验；而本表为了让网关能在租户上下文建立前校验凭证，Mapper 上关掉了租户列拦截，
 * 那些端点会跨用户甚至跨租户返回凭证记录。所有入口一律显式定义并走归属校验。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/defMcpCredential")
@Tag(name = "MCP接入凭证")
public class DefMcpCredentialController
        extends SuperSimpleController<DefMcpCredentialService, Long, DefMcpCredential> {

    private final McpProperties mcpProperties;

    @Operation(summary = "查询当前用户凭证", description = "只返回脱敏凭证，明文需调详情接口")
    @GetMapping("/list")
    public R<List<DefMcpCredentialResultVO>> list() {
        List<DefMcpCredentialResultVO> list = superService.listCurrent().stream()
                .map(item -> BeanUtil.toBean(item, DefMcpCredentialResultVO.class)
                        .setKeyMask(mask(item.getCredentialCipher())))
                .toList();
        return R.success(list);
    }

    // response = false：响应体里是明文凭证，记进操作日志等于把密钥写到日志表里
    @WebLog(value = "新建MCP凭证", response = false)
    /**
     * 可勾选的作用域清单。
     *
     * <p>由服务端下发而不是前端硬编码：前端各写一份的话，后端加了新的能力域而前端没跟上，
     * 用户就永远勾不到它——表现是「这个能力开不了」，而两边代码看起来都没问题。
     *
     * <p>清单来自 {@code McpScope.KNOWN}，也就是工具实际声明的那批码，
     * <b>不来自字典</b>：字典可编辑，加一条不存在的码进去，控制台能勾、运行时会忽略，
     * 用户会以为自己授权了。展示名可以由字典覆盖，能力清单本身不行。
     */
    @Operation(summary = "可选作用域", description = "新建或修改凭证时的作用域选项")
    @GetMapping("/scopes")
    public R<List<McpScopeOptionResultVO>> scopes() {
        return R.success(McpScope.LABELS.entrySet().stream()
                .map(entry -> McpScopeOptionResultVO.builder()
                        .code(entry.getKey())
                        .label(entry.getValue())
                        .build())
                .toList());
    }

    @Operation(summary = "新建凭证", description = "返回明文凭证与可直接粘贴的客户端配置")
    @PostMapping
    public R<DefMcpCredentialCreateResultVO> create(@RequestBody @Validated DefMcpCredentialSaveVO saveVO) {
        DefMcpCredentialCreateResultVO result = superService.create(saveVO);
        return R.success(result
                .setClientConfig(buildClientConfig(result.getCredential()))
                .setServerEntryConfig(buildServerEntryConfig(result.getCredential())));
    }

    @Parameter(name = "id", description = "凭证ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    // 明文可被反复查看，必须留痕：谁在什么时候看了哪条。同样不记响应体
    @WebLog(value = "查看MCP凭证明文", response = false)
    @Operation(summary = "凭证详情", description = "下发明文凭证，列表接口不返回该字段")
    @GetMapping("/detail")
    public R<DefMcpCredentialDetailResultVO> detail(@RequestParam Long id) {
        DefMcpCredential credential = superService.detail(id);
        return R.success(BeanUtil.toBean(credential, DefMcpCredentialDetailResultVO.class)
                .setCredential(credential.getCredentialCipher())
                .setClientConfig(buildClientConfig(credential.getCredentialCipher()))
                .setServerEntryConfig(buildServerEntryConfig(credential.getCredentialCipher())));
    }

    @WebLog("修改MCP凭证名称")
    @Operation(summary = "修改凭证", description = "只允许修改名称")
    @PutMapping
    public R<Boolean> update(@RequestBody @Validated DefMcpCredentialUpdateVO updateVO) {
        return R.success(superService.updateCredential(updateVO));
    }

    @Parameters({
            @Parameter(name = "id", description = "凭证ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY),
            @Parameter(name = "status", description = "目标状态", schema = @Schema(type = DATA_TYPE_BOOLEAN), in = ParameterIn.QUERY),
    })
    @WebLog("启停用MCP凭证")
    @Operation(summary = "启用或禁用凭证", description = "禁用后该凭证立即失效，可再次启用")
    @PutMapping("/status")
    public R<Boolean> updateStatus(@RequestParam Long id, @RequestParam Boolean status) {
        return R.success(superService.updateStatus(id, status));
    }

    @Parameter(name = "id", description = "凭证ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    @WebLog("删除MCP凭证")
    @Operation(summary = "删除凭证", description = "删除凭证，已配置该凭证的客户端将立即失效")
    @DeleteMapping
    public R<Boolean> delete(@RequestParam Long id) {
        return R.success(superService.deleteCurrent(id));
    }

    /**
     * 配置文件形态：外层带 {@code mcpServers} 容器，可整段粘进 claude_desktop_config.json 一类的配置文件。
     *
     * <p>访问地址取自配置而非前端页面域名：开发态前端与网关不同端口，生产态域名也可能变更。
     */
    private String buildClientConfig(String plainCredential) {
        return JsonUtil.toJson(Map.of(McpConstant.CLIENT_CONFIG_ROOT, buildServerEntry(plainCredential)));
    }

    /**
     * 单条目形态：只有服务器本身，供表单里一次只接受一个服务器的接入工具使用。
     *
     * <p>这类工具会把粘进去的最外层键当作服务器名，给它带 {@code mcpServers} 容器的话，
     * 条目会被命名成 mcpServers——能连通，但名字是错的。
     */
    private String buildServerEntryConfig(String plainCredential) {
        return JsonUtil.toJson(buildServerEntry(plainCredential));
    }

    private Map<String, Object> buildServerEntry(String plainCredential) {
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("url", mcpProperties.getEndpoint() + McpConstant.MCP_PATH);
        server.put("headers", Map.of(HttpHeaders.AUTHORIZATION, "Bearer " + plainCredential));
        return Map.of(McpConstant.SERVER_NAME, server);
    }

    /**
     * 生成脱敏展示串，形如 tl_mcp_...a3f9。
     *
     * <p>保留尾部而非头部：所有凭证的头部都相同，只有尾部能让用户把客户端里配置的那串与本条记录对上。
     */
    private String mask(String plainCredential) {
        if (StrUtil.isBlank(plainCredential)) {
            return null;
        }
        String tail = StrUtil.subSufByLength(plainCredential, McpConstant.CREDENTIAL_TAIL_LENGTH);
        return McpConstant.CREDENTIAL_PREFIX + McpConstant.CREDENTIAL_MASK + tail;
    }
}
