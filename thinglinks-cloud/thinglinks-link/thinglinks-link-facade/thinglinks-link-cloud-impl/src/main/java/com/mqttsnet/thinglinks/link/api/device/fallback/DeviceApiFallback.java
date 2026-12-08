package com.mqttsnet.thinglinks.link.api.device.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.link.api.device.DeviceApi;

import java.util.List;

/**
 * @program: thinglinks-cloud
 * @description: 设备API熔断
 * @packagename: com.mqttsnet.thinglinks.link.api.device.fallback
 * @author: ShiHuan Sun
 * @e-mainl: 13733918655@163.com
 * @date: 2023-05-06 12:37
 **/
public class DeviceApiFallback implements DeviceApi {


    /**
     * 修改设备连接状态
     *
     * @param id               设备ID
     * @param connectionStatus 新连接状态值
     * @return 更新结果
     */
    @Override
    public R<Boolean> updateDeviceConnectionStatus(Long id, Integer connectionStatus) {
        return R.timeout();
    }

    @Override
    public R<List<DeviceDetailsResultVO>> getDeviceDetailsByIdentifications(List<String> deviceIdentifications) {
        return R.timeout();
    }
}
