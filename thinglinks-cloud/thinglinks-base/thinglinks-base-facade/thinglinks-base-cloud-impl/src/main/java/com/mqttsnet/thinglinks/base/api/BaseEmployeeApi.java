package com.mqttsnet.thinglinks.base.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeListMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;

import java.util.List;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 员工内部接口。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@HttpExchange("/inner/baseEmployee")
public interface BaseEmployeeApi {

    @GetExchange("/self")
    R<BaseEmployeeMcpResultVO> findSelf(@RequestParam("employeeId") Long employeeId);

    @GetExchange("/listOrgs")
    R<List<BaseOrgMcpResultVO>> listOrgsByNorthbound(
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "state", required = false) Boolean state,
            @RequestParam(value = "limit", required = false) Integer limit);

    @GetExchange("/listEmployees")
    R<List<BaseEmployeeListMcpResultVO>> listEmployeesByNorthbound(
            @RequestParam(value = "realName", required = false) String realName,
            @RequestParam(value = "orgId", required = false) Long orgId,
            @RequestParam(value = "positionStatus", required = false) String positionStatus,
            @RequestParam(value = "limit", required = false) Integer limit);
}
