package com.mqttsnet.thinglinks.loginuser.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.entity.system.SysUser;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * @author tangyh
 * @version v1.0
 * @date 2022/9/29 11:05 PM
 * @create [2022/9/29 11:05 PM ] [tangyh] [初始创建]
 */
@HttpExchange
public interface SystemApi {
    /**
     * 查询用户信息
     *
     * @param id 用户ID
     * @return com.mqttsnet.basic.base.R<com.mqttsnet.thinglinks.model.entity.system.SysUser>
     * @author tangyh
     * @date 2022/11/18 2:22 PM
     * @create [2022/11/18 2:22 PM ] [tangyh] [初始创建]
     */
    @GetExchange("/defUser/{id}")
    R<SysUser> getUserById(@PathVariable("id") Long id);
}
