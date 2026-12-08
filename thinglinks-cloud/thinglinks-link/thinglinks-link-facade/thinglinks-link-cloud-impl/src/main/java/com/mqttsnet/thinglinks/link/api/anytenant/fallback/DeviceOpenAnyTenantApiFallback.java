package com.mqttsnet.thinglinks.link.api.anytenant.fallback;

import com.mqttsnet.thinglinks.device.vo.query.DeviceAuthenticationQuery;
import com.mqttsnet.thinglinks.link.api.anytenant.DeviceOpenAnyTenantApi;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceAuthenticationResultVO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * @program: thinglinks-cloud
 * @description: 设备开放API熔断
 * @author: ShiHuan Sun
 * @e-mainl: 13733918655@163.com
 * @date: 2023-05-06 12:37
 **/
public class DeviceOpenAnyTenantApiFallback implements DeviceOpenAnyTenantApi {

    @Override
    public ResponseEntity<DeviceAuthenticationResultVO> clientConnectionAuthentication(DeviceAuthenticationQuery deviceAuthenticationQuery) {
        return ResponseEntity.status(HttpStatus.REQUEST_TIMEOUT).body(new DeviceAuthenticationResultVO());
    }

}
