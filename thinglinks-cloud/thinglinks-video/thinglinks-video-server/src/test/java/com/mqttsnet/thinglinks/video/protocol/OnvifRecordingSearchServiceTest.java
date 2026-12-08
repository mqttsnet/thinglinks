package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver;
import com.mqttsnet.thinglinks.video.onvif.OnvifRecordingSearchService;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * <p>
 * ONVIF 设备端录像检索的行为约束。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-07
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ONVIF 录像检索")
class OnvifRecordingSearchServiceTest {

    private static final String DEVICE = "SIM-ONVIF-1";
    private static final String CHANNEL = "SIM-ONVIF-1-CH1";

    @Mock
    private OnvifSoapClient soapClient;
    @Mock
    private OnvifEndpointResolver endpointResolver;
    @InjectMocks
    private OnvifRecordingSearchService searchService;

    private LocalDateTime windowStart;
    private LocalDateTime windowEnd;

    @BeforeEach
    void setUp() {
        windowStart = LocalDateTime.of(2026, 9, 7, 8, 0);
        windowEnd = LocalDateTime.of(2026, 9, 7, 18, 0);
        when(endpointResolver.resolve(DEVICE)).thenReturn(endpoint("http://sim/onvif/search_service"));
    }

    private OnvifEndpointResolver.OnvifEndpoint endpoint(String searchUrl) {
        return new OnvifEndpointResolver.OnvifEndpoint("http://sim/device", "http://sim/media",
                "http://sim/ptz", "http://sim/event", searchUrl, null, "Profile_1", "admin", "pass");
    }

    /**
     * 把本地时间转成设备会返回的 UTC 字面量，避免测试写死时区。
     */
    private String utc(LocalDateTime local) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(ZoneOffset.UTC)
                .format(local.atZone(ZoneId.systemDefault()));
    }

    @Test
    @DisplayName("设备返回的 UTC 时间要换算回平台时区")
    void shouldConvertDeviceUtcToPlatformZone() {
        LocalDateTime from = LocalDateTime.of(2026, 9, 7, 9, 0);
        LocalDateTime until = LocalDateTime.of(2026, 9, 7, 10, 30);
        when(soapClient.findRecordings(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(new OnvifSoapClient.OnvifRecording(
                        "SIM_REC_1", utc(from), utc(until), "定时录像")));

        List<DeviceRecordResultVO> records =
                searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd);

        assertThat(records).hasSize(1);
        assertThat(records.get(0).getStartTime()).isEqualTo(from);
        assertThat(records.get(0).getEndTime()).isEqualTo(until);
        assertThat(records.get(0).getRecordIdentification()).isEqualTo("SIM_REC_1");
        assertThat(records.get(0).getChannelIdentification()).isEqualTo(CHANNEL);
    }

    @Test
    @DisplayName("跨窗口的录像段要裁到查询窗口内")
    void shouldClampRecordingToQueryWindow() {
        when(soapClient.findRecordings(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(new OnvifSoapClient.OnvifRecording("SIM_REC_1",
                        utc(LocalDateTime.of(2026, 9, 7, 6, 0)),
                        utc(LocalDateTime.of(2026, 9, 7, 20, 0)), "定时录像")));

        List<DeviceRecordResultVO> records =
                searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd);

        assertThat(records).hasSize(1);
        assertThat(records.get(0).getStartTime()).isEqualTo(windowStart);
        assertThat(records.get(0).getEndTime()).isEqualTo(windowEnd);
    }

    @Test
    @DisplayName("窗口外的录像段要丢掉")
    void shouldDropRecordingOutsideWindow() {
        when(soapClient.findRecordings(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(new OnvifSoapClient.OnvifRecording("SIM_REC_0",
                        utc(LocalDateTime.of(2026, 9, 6, 9, 0)),
                        utc(LocalDateTime.of(2026, 9, 6, 11, 0)), "定时录像")));

        assertThat(searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd)).isEmpty();
    }

    @Test
    @DisplayName("时间解析不了的条目跳过，不能整批失败")
    void shouldSkipUnparsableTimeInsteadOfFailing() {
        when(soapClient.findRecordings(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(
                        new OnvifSoapClient.OnvifRecording("BAD", "not-a-time", "still-not", "坏数据"),
                        new OnvifSoapClient.OnvifRecording("SIM_REC_1",
                                utc(LocalDateTime.of(2026, 9, 7, 9, 0)),
                                utc(LocalDateTime.of(2026, 9, 7, 10, 0)), "定时录像")));

        List<DeviceRecordResultVO> records =
                searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd);

        assertThat(records).extracting(DeviceRecordResultVO::getRecordIdentification)
                .containsExactly("SIM_REC_1");
    }

    @Test
    @DisplayName("设备不支持 Profile G 时要明确报错，不能装作没有录像")
    void shouldFailFastWhenSearchServiceMissing() {
        when(endpointResolver.resolve(DEVICE)).thenReturn(endpoint(null));

        assertThatThrownBy(() -> searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("Profile G");
    }

    @Test
    @DisplayName("设备报了检索服务才算支持 Profile G")
    void shouldReportSupportOnlyWhenSearchServicePresent() {
        assertThat(searchService.isSupported(DEVICE)).isTrue();

        when(endpointResolver.resolve(DEVICE)).thenReturn(endpoint(null));
        assertThat(searchService.isSupported(DEVICE)).isFalse();

        when(endpointResolver.resolve(DEVICE)).thenReturn(endpoint("   "));
        assertThat(searchService.isSupported(DEVICE)).isFalse();
    }

    @Test
    @DisplayName("解析不出设备配置时能力判定按不支持处理，不抛异常")
    void shouldTreatResolveFailureAsUnsupported() {
        when(endpointResolver.resolve(DEVICE)).thenThrow(BizException.wrap("设备不存在"));

        assertThat(searchService.isSupported(DEVICE)).isFalse();
    }

    @Test
    @DisplayName("结果按开始时间升序")
    void shouldSortByStartTime() {
        when(soapClient.findRecordings(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(
                        new OnvifSoapClient.OnvifRecording("LATE",
                                utc(LocalDateTime.of(2026, 9, 7, 14, 0)),
                                utc(LocalDateTime.of(2026, 9, 7, 15, 0)), "定时录像"),
                        new OnvifSoapClient.OnvifRecording("EARLY",
                                utc(LocalDateTime.of(2026, 9, 7, 9, 0)),
                                utc(LocalDateTime.of(2026, 9, 7, 10, 0)), "定时录像")));

        assertThat(searchService.listRecords(DEVICE, CHANNEL, windowStart, windowEnd))
                .extracting(DeviceRecordResultVO::getRecordIdentification)
                .containsExactly("EARLY", "LATE");
    }
}
