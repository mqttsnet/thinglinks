package com.mqttsnet.thinglinks.ai.tool.iot.device;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceLocationsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 设备地理位置。取数走 {@link DeviceMcpFacade#listDeviceLocations}，底层为 {@code /inner/mcp/device}。
 *
 * <p><b>「查不到位置」与「设备有问题」是两回事。</b>位置存在独立的表里，靠人工或导入录入，
 * 设备正常在线却没有位置记录是常态。所以本工具把请求里给了、却没有位置的设备
 * 单独放进 {@code withoutLocation} 原样带回——只看返回条数的话，
 * 「3 台里查到 1 台」会被读成「另外 2 台不存在」，那是错的。
 *
 * <p>不做地理计算。「离某点最近的设备」「两台设备相距多远」这类问题需要距离运算，
 * 平台侧没有这个能力，硬用经纬度在工具层算会给出一个看不出对错的数——
 * 需要时请把坐标交给用户或专门的地理服务。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceLocationTool {

    /** 与下游一致，见 DeviceMcpInnerController */
    private static final int MAX_LIMIT = 200;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentifications 设备标识，逗号分隔；与行政区划至少给一个
     * @param provinceCode          省级行政区编码
     * @param cityCode              地市级行政区编码
     * @param regionCode            区县级行政区编码
     * @param limit                 返回条数上限
     */
    public DeviceLocationsResultVO listDeviceLocations(String deviceIdentifications, String provinceCode,
                                                      String cityCode, String regionCode, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        List<String> requested = split(deviceIdentifications);
        ArgumentAssert.isTrue(!requested.isEmpty() || StrUtil.isNotBlank(provinceCode)
                        || StrUtil.isNotBlank(cityCode) || StrUtil.isNotBlank(regionCode),
                "至少给一个筛选条件：设备标识，或省/市/区县编码。要先拿到设备标识请用 list_devices");

        int normalizedLimit = limit == null || limit <= 0 ? 20 : Math.min(limit, MAX_LIMIT);

        R<List<DeviceLocationMcpResultVO>> result = deviceMcpFacade.listDeviceLocations(
                requested.isEmpty() ? null : String.join(",", requested),
                provinceCode, cityCode, regionCode, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        List<DeviceLocationMcpResultVO> source = result.getData();
        if (source == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "查询设备位置失败，请稍后重试");
        }

        // 下游多取一条用于判断截断，这里按上限裁回去
        boolean truncated = source.size() > normalizedLimit;
        List<DeviceLocationMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        Set<String> located = kept.stream()
                .map(DeviceLocationMcpResultVO::getDeviceIdentification)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 只在按设备标识查时才算得出「谁没录」；按行政区划查时请求方本来就没给设备清单
        List<String> withoutLocation = requested.stream()
                .filter(device -> !located.contains(device))
                .toList();

        log.info("[ai-mcp] listDeviceLocations tenantId={} requested={} located={} withoutLocation={} truncated={}",
                tenantId, requested.size(), kept.size(), withoutLocation.size(), truncated);

        return DeviceLocationsResultVO.builder()
                .count(kept.size())
                .truncated(truncated)
                .locations(kept.stream().map(DeviceLocationTool::toLocation).toList())
                .withoutLocation(withoutLocation)
                .build();
    }

    private static DeviceLocationsResultVO.Location toLocation(DeviceLocationMcpResultVO source) {
        return DeviceLocationsResultVO.Location.builder()
                .deviceIdentification(source.getDeviceIdentification())
                .latitude(source.getLatitude())
                .longitude(source.getLongitude())
                .fullName(source.getFullName())
                .provinceCode(source.getProvinceCode())
                .cityCode(source.getCityCode())
                .regionCode(source.getRegionCode())
                .remark(source.getRemark())
                .build();
    }

    /** 分隔符放宽到中英文标点，模型转述用户时常用中文顿号 */
    private static List<String> split(String text) {
        if (StrUtil.isBlank(text)) {
            return List.of();
        }
        return Arrays.stream(text.split("[,，、\\s]+"))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
    }
}
