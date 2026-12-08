package com.mqttsnet.thinglinks.link.api.anytenant;

import com.mqttsnet.thinglinks.device.vo.query.DeviceAuthenticationQuery;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceAuthenticationResultVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * @program: thinglinks-cloud
 * @description: 设备-开放接口API
 * @author: ShiHuan Sun
 * @e-mainl: 13733918655@163.com
 * @date: 2023-05-06 12:35
 **/
@HttpExchange("/anyTenant/deviceOpen")
public interface DeviceOpenAnyTenantApi {


    @Operation(summary = "Device connection aluthentication", description = "If the authentication succeeds, the status code 200 is returned. If the authentication fails, the advanced status code is returned")
    @PostExchange(value = "/clientConnectionAuthentication", contentType = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DeviceAuthenticationResultVO> clientConnectionAuthentication(@RequestBody DeviceAuthenticationQuery deviceAuthenticationQuery);

}
