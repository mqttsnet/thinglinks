package com.mqttsnet.thinglinks.system.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;

/**
 * MCP 接入凭证
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
public interface DefMcpCredentialFacade {

    /**
     * 校验明文凭证并返回身份快照，供网关还原请求上下文。
     * 凭证不存在、已禁用或已过期时 data 为 null。
     *
     * @param param 校验入参
     * @return 身份快照
     */
    R<DefMcpCredentialIdentityResultVO> verify(DefMcpCredentialVerifyParamVO param);
}
