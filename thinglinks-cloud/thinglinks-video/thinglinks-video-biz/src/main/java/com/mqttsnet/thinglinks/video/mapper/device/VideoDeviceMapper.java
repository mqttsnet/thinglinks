package com.mqttsnet.thinglinks.video.mapper.device;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

/**
 * Mapper 接口 - 统一设备表
 *
 * @author mqttsnet
 * @date 2026-03-31
 */
@Repository
public interface VideoDeviceMapper extends SuperMapper<VideoDevice> {

    /**
     * 读取并锁定设备当前行，锁持续到调用方事务提交/回滚。
     */
    VideoDevice selectOneByDeviceIdentificationForUpdate(
            @Param("deviceIdentification") String deviceIdentification);
}
