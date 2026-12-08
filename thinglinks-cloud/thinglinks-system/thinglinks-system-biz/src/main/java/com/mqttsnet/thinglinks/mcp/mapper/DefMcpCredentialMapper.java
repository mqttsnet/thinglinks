package com.mqttsnet.thinglinks.mcp.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import org.springframework.stereotype.Repository;

/**
 * <p>
 * Mapper 接口
 * MCP接入凭证
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Repository
@InterceptorIgnore(tenantLine = "true", dynamicTableName = "true")
public interface DefMcpCredentialMapper extends SuperMapper<DefMcpCredential> {

}
