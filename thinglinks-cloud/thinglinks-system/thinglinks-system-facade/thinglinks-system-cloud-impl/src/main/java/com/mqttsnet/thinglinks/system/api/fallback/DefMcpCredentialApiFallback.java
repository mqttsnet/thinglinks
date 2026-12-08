package com.mqttsnet.thinglinks.system.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.api.DefMcpCredentialApi;

/**
 * DefMcpCredentialApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>校验不可用时返回超时而非空身份，避免网关把降级结果当成校验通过。
 *
 * @author mqttsnet
 */
public class DefMcpCredentialApiFallback implements DefMcpCredentialApi {

    @Override
    public R<DefMcpCredentialIdentityResultVO> verify(DefMcpCredentialVerifyParamVO param) {
        return R.timeout();
    }
}
