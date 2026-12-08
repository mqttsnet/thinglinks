package com.mqttsnet.thinglinks.loginuser.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * @author tangyh
 * @version v1.0
 * @date 2022/9/29 11:05 PM
 * @create [2022/9/29 11:05 PM ] [tangyh] [初始创建]
 */
@HttpExchange
public interface OauthApi {

    /**
     * 查询可用的 资源编码
     *
     * @param employeeId    员工ID， 不能为空
     * @param applicationId 应用ID， 可以为空
     * @return com.mqttsnet.basic.base.R<java.util.List < java.lang.String>>
     * @author tangyh
     * @date 2022/11/18 2:25 PM
     * @create [2022/11/18 2:25 PM ] [tangyh] [初始创建]
     */
    @GetExchange("/anyone/findVisibleResource")
    R<List<String>> findVisibleResource(@RequestParam(value = "employeeId") Long employeeId,
                                        @RequestParam(value = "applicationId", required = false) Long applicationId);
}
