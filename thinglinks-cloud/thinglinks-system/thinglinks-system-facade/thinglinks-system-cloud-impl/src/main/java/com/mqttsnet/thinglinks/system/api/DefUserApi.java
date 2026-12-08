package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserDetailsResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserResultVO;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用户
 *
 * @author zuihou
 * @date 2019/07/02
 */
@HttpExchange
public interface DefUserApi {
    /**
     * 查询所有的用户id
     *
     * @return 用户id
     */

    @PostExchange(value = "/defUser/findAllUserId")
    R<List<Long>> findAllUserId();


    /**
     * 根据id查询实体
     *
     * @param ids 唯一键（可能不是主键ID)
     * @return
     */
    @PostExchange("/echo/user/findByIds")
    Map<Serializable, Object> findByIds(@RequestParam(value = "ids") Set<String> ids);

    @PostExchange(value = "/defUser/queryIds")
    R<List<DefUserResultVO>> queryIds(@RequestBody @NotEmpty(message = "ID集合不能为空") List<?> ids);


    @PostExchange(value = "/defUser/getDefUserByIds")
    R<List<DefUserDetailsResultVO>> getDefUserByIds(@RequestBody @NotEmpty(message = "ID集合不能为空") List<Long> ids);
}
