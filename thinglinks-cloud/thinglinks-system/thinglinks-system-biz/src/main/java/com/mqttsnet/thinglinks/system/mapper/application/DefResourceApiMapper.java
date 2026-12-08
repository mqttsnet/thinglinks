package com.mqttsnet.thinglinks.system.mapper.application;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import com.mqttsnet.thinglinks.system.entity.application.DefResourceApi;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * <p>
 * Mapper 接口
 * 资源接口
 * </p>
 *
 * @author mqttsnet
 * @date 2021-09-17
 */
@Repository
@InterceptorIgnore(tenantLine = "true", dynamicTableName = "true")
public interface DefResourceApiMapper extends SuperMapper<DefResourceApi> {

    /** 查询系统中配置的所有API与资源编码 */
    @Select("""
            SELECT ra.uri, ra.request_method, CASE WHEN r.state = 1 THEN r.code END AS code
            FROM def_resource_api ra LEFT JOIN def_resource r ON r.id = ra.resource_id
            ORDER BY r.sort_value
            """)
    List<ResourceApiVO> findAllApi();
}
