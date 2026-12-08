package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * MCP 接入凭证
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@HttpExchange("/inner/defMcpCredential")
public interface DefMcpCredentialApi {

    /**
     * 校验明文凭证并返回身份快照
     */
    @PostExchange("/verify")
    R<DefMcpCredentialIdentityResultVO> verify(@RequestBody DefMcpCredentialVerifyParamVO param);
}
