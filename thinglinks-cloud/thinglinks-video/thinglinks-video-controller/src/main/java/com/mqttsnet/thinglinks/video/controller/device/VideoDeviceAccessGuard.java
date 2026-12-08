package com.mqttsnet.thinglinks.video.controller.device;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Description:
 * 设备操作的数据范围闸门。
 *
 * <p>控制类接口（云台、设备控制）必须校验数据范围：否则列表页虽然按组织过滤，
 * 只要拿到设备编号，谁都能去转别人组织的云台、重启别人组织的设备。真正的闸门在
 * "能不能看见这台设备"，而不是在被操作的那张业务表上——过滤预置位表挡不住云台命令。</p>
 *
 * <p>只在控制器层使用。数据范围要求请求头带页面路径，控制台的请求统一带了；
 * 而任务执行方、SIP 回调这些没有页面上下文的入口一旦走到这里会直接抛异常，
 * 所以它们仍旧走 {@code DeviceProtocolResolver.resolve(String)} 那条不带闸门的路径。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Component
@RequiredArgsConstructor
public class VideoDeviceAccessGuard {

    private final VideoDeviceService videoDeviceService;

    /**
     * 校验当前登录人能操作这台设备，并把设备一并返回。
     *
     * <p>返回设备而不是只返回布尔，是为了让调用方拿它去解析协议，避免对同一行再查一次库。</p>
     *
     * <p>查不到与无权限故意合并成同一句提示：分开说等于告诉调用方"这个编号是存在的"，
     * 白白泄露了别的组织有哪些设备。</p>
     *
     * @param deviceIdentification 设备国标编号
     * @return 当前登录人可见的设备
     */
    public VideoDeviceResultVO requireAccessible(String deviceIdentification) {
        // 紧挨着设备查询开启，中间不能夹别的查询：数据范围是一次性的，会被下一条 SQL 吃掉。
        // getByDeviceIdentification 直接走 selectOne，没有缓存挡在前面，这条 SQL 一定会发出去。
        DataScopeHelper.startDataScope("video_device");
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在或无权操作: " + deviceIdentification);
        }
        return device;
    }
}
