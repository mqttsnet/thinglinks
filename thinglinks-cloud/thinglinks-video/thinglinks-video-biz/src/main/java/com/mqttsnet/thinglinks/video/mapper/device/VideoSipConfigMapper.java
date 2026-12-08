package com.mqttsnet.thinglinks.video.mapper.device;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import org.springframework.stereotype.Repository;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Repository
public interface VideoSipConfigMapper extends SuperMapper<VideoSipConfig> {

    /**
     * Current-tenant cache rebuild only: reads every enabled organization in the already-selected
     * tenant datasource. Ordinary CRUD/list methods keep tenant-line isolation.
     */
    @InterceptorIgnore(tenantLine = "true")
    List<VideoSipConfig> listEnabledForCacheRefresh();
}
