package com.mqttsnet.thinglinks.system.facade.impl;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.service.DefMcpCredentialService;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.facade.DefMcpCredentialFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * MCP 接入凭证
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Service
@RequiredArgsConstructor
public class DefMcpCredentialFacadeImpl implements DefMcpCredentialFacade {
    private final DefMcpCredentialService defMcpCredentialService;

    /**
     * 与 {@code DefMcpCredentialInnerController.verify} 逐行对应：两条部署路径的行为不能漂。
     * 先判身份再记使用的理由见那里。
     */
    @Override
    public R<DefMcpCredentialIdentityResultVO> verify(DefMcpCredentialVerifyParamVO param) {
        DefMcpCredential credential = defMcpCredentialService.verify(param.getCredential());
        if (credential == null) {
            return R.success(null);
        }
        DefMcpCredentialIdentityResultVO identity = defMcpCredentialService.resolveIdentity(credential);
        if (identity != null && StrUtil.isNotBlank(param.getIp())) {
            defMcpCredentialService.markUsed(credential.getId(), param.getIp());
        }
        return R.success(identity);
    }
}
