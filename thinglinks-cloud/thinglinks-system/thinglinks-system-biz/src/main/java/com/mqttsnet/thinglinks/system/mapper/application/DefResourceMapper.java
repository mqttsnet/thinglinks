package com.mqttsnet.thinglinks.system.mapper.application;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.system.entity.application.DefResource;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * Mapper 接口
 * 资源
 * </p>
 *
 * @author mqttsnet
 * @date 2021-09-13
 */
@Repository
@InterceptorIgnore(tenantLine = "true", dynamicTableName = "true")
public interface DefResourceMapper extends SuperMapper<DefResource> {
    /** 实时评估授权期限。应用到期或授权撤销后，下一次权限查询即生效。 */
    List<Long> findActiveResourceIds(@Param("tenantId") Long tenantId,
                                     @Param("applications") List<Long> applications,
                                     @Param("now") LocalDateTime now);

    /**
     * 删除 角色-资源关系表
     *
     * @param resourceIds 资源id
     * @return int
     * @author mqttsnet
     * @date 2021/9/17 10:51 下午
     * @create [2021/9/17 10:51 下午 ] [mqttsnet] [初始创建]
     */
    int deleteRoleResourceRelByResourceId(@Param("resourceIds") List<Long> resourceIds);

}
