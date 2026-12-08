package com.mqttsnet.thinglinks.video.mapper.record;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Description:
 * 录像计划 Mapper。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Repository
public interface VideoRecordPlanMapper extends SuperMapper<VideoRecordPlan> {

}
