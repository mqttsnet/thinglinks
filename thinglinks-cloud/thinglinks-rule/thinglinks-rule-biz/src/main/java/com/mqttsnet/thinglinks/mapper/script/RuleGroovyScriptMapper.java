package com.mqttsnet.thinglinks.mapper.script;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.entity.script.RuleGroovyScript;
import org.springframework.stereotype.Repository;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * Mapper 接口
 * 规则脚本表
 * </p>
 *
 * @author mqttsnet
 * @date 2025-03-24 09:54:10
 * @create [2025-03-24 09:54:10] [mqttsnet]
 */
@Repository
public interface RuleGroovyScriptMapper extends SuperMapper<RuleGroovyScript> {
    String IDENTITY_COLUMNS = "id, script_type, channel_code, product_identification, topic_pattern, object_version";

    @Select("SELECT " + IDENTITY_COLUMNS + " FROM rule_groovy_script WHERE id = #{id} FOR UPDATE")
    @Select(value = "SELECT " + IDENTITY_COLUMNS + " FROM rule_groovy_script WITH (UPDLOCK, ROWLOCK) WHERE id = #{id}", databaseId = "sqlserver")
    RuleGroovyScript lockIdentity(@Param("id") Long id);

}


