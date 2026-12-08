package com.mqttsnet.thinglinks.inner.controller;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.service.DefMcpCredentialService;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 接入凭证内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p>网关据此把 MCP 请求的凭证还原成请求上下文，替代 Sa-Token 会话。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RestController
@RequestMapping("/inner/defMcpCredential")
@RequiredArgsConstructor
@Tag(name = "inner-MCP接入凭证")
public class DefMcpCredentialInnerController {

    private final DefMcpCredentialService defMcpCredentialService;

    /**
     * 校验明文凭证并返回身份快照。
     *
     * <p>明文凭证走请求体，不放查询参数，避免进入访问日志。
     * 校验不通过返回 data 为 null 的成功响应，由调用方决定拒绝方式。
     *
     * <p><b>调用方带缓存</b>（见 cloud-impl 的 {@code DefMcpCredentialFacadeImpl}），
     * 所以这里每被调到一次，代表的是一次缓存回源，而不是一次工具调用。
     * {@code lastUsedTime} 因此是「最近一次回源」的时间，精度到缓存 TTL 这一级——
     * 对一个审计字段够用，不要为了把它做准而去掉缓存。
     */
    @Operation(summary = "校验凭证", description = "网关还原 MCP 请求上下文用")
    @PostMapping("/verify")
    public R<DefMcpCredentialIdentityResultVO> verify(@RequestBody @Validated DefMcpCredentialVerifyParamVO param) {
        DefMcpCredential credential = defMcpCredentialService.verify(param.getCredential());
        if (credential == null) {
            return R.success(null);
        }
        DefMcpCredentialIdentityResultVO identity = defMcpCredentialService.resolveIdentity(credential);
        // 先判身份再记使用：resolveIdentity 返回 null 表示持有人被停用或企业已到期，这是一次
        // 被拒的请求。若在它之前就写 lastUsedTime，会把拒绝也记成「用过」，
        // 排查「凭证是不是被盗用」时会看到一串根本没放行的使用记录
        if (identity != null && StrUtil.isNotBlank(param.getIp())) {
            defMcpCredentialService.markUsed(credential.getId(), param.getIp());
        }
        return R.success(identity);
    }
}
