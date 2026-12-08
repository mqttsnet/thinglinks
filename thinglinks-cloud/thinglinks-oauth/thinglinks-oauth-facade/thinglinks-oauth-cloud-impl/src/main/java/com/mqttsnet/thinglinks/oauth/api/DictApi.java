package com.mqttsnet.thinglinks.oauth.api;

import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.Serializable;
import java.util.Map;
import java.util.Set;

/**
 * 数据字典API
 *
 * @author zuihou
 * @date 2019/07/26
 */
@HttpExchange
public interface DictApi {

    /**
     * 根据id查询实体
     *
     * @param ids 唯一键（可能不是主键ID)
     * @return
     */
    @PostExchange("/echo/dict/findByIds")
    Map<Serializable, Object> findByIds(@RequestParam(value = "ids") Set<String> ids);

}
