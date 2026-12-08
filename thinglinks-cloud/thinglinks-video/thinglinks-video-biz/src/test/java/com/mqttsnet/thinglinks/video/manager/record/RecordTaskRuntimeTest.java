package com.mqttsnet.thinglinks.video.manager.record;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.lock.RedisDistributedLock;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.file.facade.FileFacade;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordFile;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.manager.record.VideoRecordFileManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleResult;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import com.mqttsnet.thinglinks.video.service.record.impl.VideoRecordFileServiceImpl;
import com.mqttsnet.thinglinks.video.service.record.impl.VideoRecordPlanScheduleServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.InOrder;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.ObjectProvider;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;

/** 录像调度与清理：候选集是本租户的启用计划，一次查完逐个执行，单个计划失败不拖累其余。 */
@ExtendWith(MockitoExtension.class)
class RecordTaskRuntimeTest {

    private static final long TENANT = 41L;

    /**
     * 纯单测没有 MyBatis 上下文，lambda 条件构造器取不到 {@code TableInfo}，
     * 任何 {@code Wraps.lbQ()} 都会抛 MybatisPlusException。这里手动注册一次实体元信息。
     */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), VideoRecordFile.class);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void scheduleRunsEveryActivePlanAndRestoresTheCaller() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, mock(ZlmMediaServerOpenAnyTenantService.class),
                immediateSupplierLock(), mock(StreamInfoManager.class),
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());
        when(plans.listActivePlans()).thenReturn(List.of(plan(101L), plan(102L)));
        List<ExecutionScope> observed = new ArrayList<>();
        when(mediaServers.getVideoMediaServerResultDTO(anyString())).thenAnswer(invocation -> {
            observed.add(scope(invocation.getArgument(0)));
            return null;
        });
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        RecordScheduleResult result = schedule.executeSchedule(TENANT);

        // 两条计划的流媒体节点都解析为 null，谁也没录上：这里要的是 skipped 而不是 succeeded，
        // 本用例验的是"每条计划都被执行过 + 调用方上下文被还原"，与录没录上无关
        assertEquals(new RecordScheduleResult(2, 0, 2, 0), result);
        // 任务只装租户，不再装组织：companyId 必须是空的，否则又会拼出 created_org_id 条件。
        assertEquals(List.of(
                new ExecutionScope("media-101", TENANT, null, "41"),
                new ExecutionScope("media-102", TENANT, null, "41")), observed);
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void scheduleFailureIsCountedAndDoesNotStarveTheLaterPlan() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, mock(ZlmMediaServerOpenAnyTenantService.class),
                immediateSupplierLock(), mock(StreamInfoManager.class),
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());
        when(plans.listActivePlans()).thenReturn(List.of(plan(401L), plan(402L)));
        when(mediaServers.getVideoMediaServerResultDTO("media-401"))
                .thenAnswer(invocation -> {
                    throw new IllegalStateException("synthetic plan failure");
                });
        when(mediaServers.getVideoMediaServerResultDTO("media-402")).thenReturn(null);
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());

        RecordScheduleResult result = schedule.executeSchedule(TENANT);

        // 前一条抛异常记 failed，后一条的节点解析为 null 所以什么都没录，记 skipped 而非 succeeded
        assertEquals(new RecordScheduleResult(2, 0, 1, 1), result);
        verify(mediaServers).getVideoMediaServerResultDTO("media-402");
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
    }

    @Test
    void lockContentionSkipsWithoutExecutingThePlan() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, mock(ZlmMediaServerOpenAnyTenantService.class),
                new InMemoryRedisLock(false), mock(StreamInfoManager.class),
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());
        when(plans.listActivePlans()).thenReturn(List.of(plan(403L)));

        RecordScheduleResult result = schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 1, 0), result);
        verifyNoInteractions(mediaServers);
    }

    @Test
    void cleanupDeletesStoredFilesThenMarksThemExpired() {
        CleanupFixture f = cleanupFixture(plan(201L), plan(202L));
        when(f.files.list(anyWrapper())).thenReturn(List.of(expiredRow(9001L)));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.success(true));
        when(f.files.update(any(VideoRecordFile.class), any())).thenReturn(true);
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        RecordCleanupResult result = f.cleanup.cleanExpiredFiles(TENANT);

        assertEquals(new RecordCleanupResult(2, 2, 0, 2), result);
        // 必须先删物理文件：反过来的话删除一失败，行已被标过期，下轮再也选不中，文件永远留着
        InOrder order = inOrder(f.fileFacade, f.files);
        order.verify(f.fileFacade).deleteByIds(List.of(9001L));
        order.verify(f.files).update(any(VideoRecordFile.class), any());
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    /** 没有到期文件时不该发 UPDATE，也不该去调文件服务。 */
    @Test
    void cleanupSkipsTheUpdateWhenNothingHasExpired() {
        CleanupFixture f = cleanupFixture(plan(211L));
        when(f.files.list(anyWrapper())).thenReturn(List.of());

        RecordCleanupResult result = f.cleanup.cleanExpiredFiles(TENANT);

        assertEquals(new RecordCleanupResult(1, 1, 0, 0), result);
        verify(f.files, never()).update(any(VideoRecordFile.class), any());
        verify(f.fileFacade, never()).deleteByIds(any());
    }

    /** 物理文件没删掉要计为失败：否则保留天数只是把行标了个状态，OSS 一直在涨。 */
    @Test
    void cleanupCountsStorageDeletionFailureAsFailure() {
        CleanupFixture f = cleanupFixture(plan(221L));
        when(f.files.list(anyWrapper())).thenReturn(List.of(expiredRow(9002L)));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.fail("oss unavailable"));
        when(f.files.update(any(VideoRecordFile.class), any())).thenReturn(true);

        RecordCleanupResult result = f.cleanup.cleanExpiredFiles(TENANT);

        assertEquals(new RecordCleanupResult(1, 0, 1, 1), result);
    }

    /** 一条计划清理失败不能拖累后面的计划。 */
    @Test
    void cleanupContinuesAfterOnePlanFailsInsteadOfAbortingTheTenant() {
        CleanupFixture f = cleanupFixture(plan(301L), plan(302L));
        when(f.files.list(anyWrapper())).thenReturn(List.of(expiredRow(9003L)));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.success(true));
        when(f.files.update(any(VideoRecordFile.class), any()))
                .thenThrow(new IllegalStateException("synthetic update failure"))
                .thenReturn(true);
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());

        RecordCleanupResult result = assertDoesNotThrow(() -> f.cleanup.cleanExpiredFiles(TENANT));

        assertEquals(new RecordCleanupResult(2, 1, 1, 1), result);
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
    }

    /** UPDATE 影响 0 行说明没真正落库，要计为失败而不是悄悄算成功。 */
    @Test
    void cleanupCountsAnIneffectiveUpdateAsFailure() {
        CleanupFixture f = cleanupFixture(plan(401L), plan(402L));
        when(f.files.list(anyWrapper()))
                .thenReturn(List.of(expiredRow(9004L), expiredRow(9005L), expiredRow(9006L)));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.success(true));
        when(f.files.update(any(VideoRecordFile.class), any())).thenReturn(false).thenReturn(true);

        RecordCleanupResult result = f.cleanup.cleanExpiredFiles(TENANT);

        assertEquals(new RecordCleanupResult(2, 1, 1, 3), result);
    }

    private CleanupFixture cleanupFixture(VideoRecordPlan... activePlans) {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoRecordFileManager files = mock(VideoRecordFileManager.class);
        FileFacade fileFacade = mock(FileFacade.class);
        VideoRecordFileService cleanup = new VideoRecordFileServiceImpl(fileFacade, plans,
                mock(VideoMediaServerService.class), mock(MediaNodeServiceFactory.class),
                mock(DistributedLock.class));
        ReflectionTestUtils.setField(cleanup, "superManager", files);
        when(plans.listActivePlans()).thenReturn(List.of(activePlans));
        return new CleanupFixture(cleanup, plans, files, fileFacade);
    }

    /** {@code list(Wrapper)} 与 {@code list(IPage)} 重载同名，裸 any() 无法消歧 */
    @SuppressWarnings("unchecked")
    private static Wrapper<VideoRecordFile> anyWrapper() {
        return any(Wrapper.class);
    }

    private VideoRecordFile expiredRow(long fileId) {
        VideoRecordFile row = new VideoRecordFile();
        row.setId(fileId + 100_000L);
        row.setFileId(fileId);
        return row;
    }

    private record CleanupFixture(VideoRecordFileService cleanup,
                                  VideoRecordPlanService plans,
                                  VideoRecordFileManager files,
                                  FileFacade fileFacade) {
    }

    @Test
    void recordTaskApisExposeAggregateResults() throws NoSuchMethodException {
        assertNotEquals(Void.TYPE, VideoRecordPlanScheduleService.class
                .getMethod("executeSchedule", Long.class).getReturnType());
        assertNotEquals(Integer.TYPE, VideoRecordFileService.class
                .getMethod("cleanExpiredFiles", Long.class).getReturnType());
    }

    /** 录像必须打在通道真实的 app/stream 上，而不是流媒体节点标识上。 */
    @Test
    void cloudPlanStartsRecordingOnTheChannelLiveStreamNotTheMediaNodeId() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
        StreamInfoManager streams = mock(StreamInfoManager.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, zlm, immediateSupplierLock(), streams,
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());

        VideoRecordPlan plan = cloudPlan(601L);
        when(plans.listActivePlans()).thenReturn(List.of(plan));
        VideoMediaServerResultDTO node = new VideoMediaServerResultDTO();
        node.setMediaIdentification("zlm-a@1");
        when(mediaServers.getVideoMediaServerResultDTO("zlm-a@1")).thenReturn(node);
        StreamInfo live = new StreamInfo();
        live.setApp("rtp");
        live.setStream("0BADC0DE");
        when(streams.get("34020000001320000001", "34020000001310000001",
                InviteSessionTypeEnum.PLAY.getValue())).thenReturn(Optional.of(live));
        when(zlm.isRecording(node, "rtp", "0BADC0DE")).thenReturn(false);
        when(zlm.startRecord(node, "rtp", "0BADC0DE", "mp4", 3600)).thenReturn(true);

        schedule.executeSchedule(TENANT);

        verify(zlm).startRecord(node, "rtp", "0BADC0DE", "mp4", 3600);
        // 节点标识绝不能出现在 stream 位置上
        verify(zlm, never()).startRecord(any(), anyString(), eq("zlm-a@1"), anyString(), anyInt());
    }

    /** 通道当前没有在推的流时，本轮什么都不做，而不是拿着错的流名去调 ZLM。 */
    @Test
    void cloudPlanWithoutLiveStreamDoesNotTouchZlm() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
        StreamInfoManager streams = mock(StreamInfoManager.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, zlm, immediateSupplierLock(), streams,
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());

        when(plans.listActivePlans()).thenReturn(List.of(cloudPlan(602L)));
        VideoMediaServerResultDTO node = new VideoMediaServerResultDTO();
        when(mediaServers.getVideoMediaServerResultDTO("zlm-a@1")).thenReturn(node);
        when(streams.get(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        schedule.executeSchedule(TENANT);

        verifyNoInteractions(zlm);
    }

    /** 认不出来的调度类型必须当成"不录"：录像要占存储和带宽，兜底不能是全天开录。 */
    @Test
    void unknownScheduleTypeStopsRecordingInsteadOfRecordingAllDay() {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
        StreamInfoManager streams = mock(StreamInfoManager.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, zlm, immediateSupplierLock(), streams,
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());

        VideoRecordPlan plan = cloudPlan(603L);
        plan.setScheduleRule("{\"type\":\"cron\",\"cron\":\"0 0 8 * * ?\"}");
        when(plans.listActivePlans()).thenReturn(List.of(plan));
        VideoMediaServerResultDTO node = new VideoMediaServerResultDTO();
        when(mediaServers.getVideoMediaServerResultDTO("zlm-a@1")).thenReturn(node);
        StreamInfo live = new StreamInfo();
        live.setApp("rtp");
        live.setStream("0BADC0DE");
        when(streams.get(anyString(), anyString(), anyString())).thenReturn(Optional.of(live));
        when(zlm.isRecording(node, "rtp", "0BADC0DE")).thenReturn(false);

        schedule.executeSchedule(TENANT);

        verify(zlm, never()).startRecord(any(), anyString(), anyString(), anyString(), anyInt());
    }

    private VideoRecordPlan cloudPlan(long id) {
        VideoRecordPlan plan = plan(id);
        plan.setPlanType(1);
        plan.setMediaIdentification("zlm-a@1");
        plan.setDeviceIdentification("34020000001320000001");
        plan.setChannelIdentification("34020000001310000001");
        plan.setRecordFormat("mp4");
        plan.setSegmentDuration(3600);
        return plan;
    }

    private DistributedLock immediateSupplierLock() {
        return new InMemoryRedisLock(true);
    }

    /** 保留真实锁的回调、异常捕获及释放语义，只替换 Redis 获取/释放边界。 */
    private static final class InMemoryRedisLock extends RedisDistributedLock {
        private final boolean acquired;

        private InMemoryRedisLock(boolean acquired) {
            super(null);
            this.acquired = acquired;
        }

        @Override
        public boolean lock(String key, long expire, int retryTimes, long sleepMillis) {
            return acquired;
        }

        @Override
        public boolean releaseLock(String key) {
            return true;
        }
    }

    private VideoRecordPlan plan(long id) {
        VideoRecordPlan plan = new VideoRecordPlan();
        plan.setId(id);
        plan.setPlanName("plan-" + id);
        plan.setPlanStatus(1);
        plan.setPlanType(1);
        plan.setMediaIdentification("media-" + id);
        plan.setScheduleRule("{\"type\":\"always\"}");
        plan.setRetentionDays(1);
        return plan;
    }

    private void installCallerState() {
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.setCurrentDeptId(9902L);
        ContextUtil.setLogTraceId("caller-trace");
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        MDC.put("Authorization", "caller-token");
    }

    private ExecutionScope scope(String mediaIdentification) {
        assertTenantOnlyScope();
        return new ExecutionScope(mediaIdentification, ContextUtil.getTenantId(),
                ContextUtil.getCurrentCompanyId(), MDC.get(ContextConstants.TENANT_ID_HEADER));
    }

    private void assertTenantOnlyScope() {
        assertEquals(TENANT, ContextUtil.getTenantId());
        assertNull(ContextUtil.getCurrentCompanyId());
        assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
        assertNull(MDC.get("Authorization"));
    }

    private record ExecutionScope(String mediaIdentification, Long tenantId,
                                  Long companyId, String mdcTenantId) {
    }

    // ==================== 设备端录像 ====================

    /**
     * 设备端录像计划不能只打一行 debug 日志就返回：那样页面显示「已启用」却一条命令都不发。
     * 窗口内必须真的把开始命令下发到设备。
     */
    @Test
    void devicePlanInsideTheWindowIssuesTheStartCommand() {
        DeviceFixture f = deviceFixture(devicePlan(701L, ALWAYS));
        when(f.state.isRecording(701L)).thenReturn(false);
        when(f.recordControl.setDeviceRecording(DEVICE, CHANNEL, true)).thenReturn(true);

        f.schedule.executeSchedule(TENANT);

        verify(f.recordControl).setDeviceRecording(DEVICE, CHANNEL, true);
        verify(f.state).markRecording(701L);
    }

    /**
     * 设备端没有"当前是否在录"的查询命令，重复下发的代价是每轮都要等一次 SIP 应答。
     * 已经在录时不再重发，只把状态续期，免得长窗口里 TTL 先到期。
     */
    @Test
    void devicePlanAlreadyRecordingRefreshesStateWithoutResendingTheCommand() {
        DeviceFixture f = deviceFixture(devicePlan(702L, ALWAYS));
        when(f.state.isRecording(702L)).thenReturn(true);

        RecordScheduleResult result = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 1, 0), result);
        verifyNoInteractions(f.recordControl);
        verify(f.state).markRecording(702L);
    }

    /** 窗口结束时下发一次停止命令并清掉状态，下一轮就不会再发。 */
    @Test
    void devicePlanLeavingTheWindowStopsOnceAndClearsState() {
        DeviceFixture f = deviceFixture(devicePlan(703L, NEVER));
        when(f.state.isRecording(703L)).thenReturn(true);
        when(f.recordControl.setDeviceRecording(DEVICE, CHANNEL, false)).thenReturn(true);

        f.schedule.executeSchedule(TENANT);

        verify(f.recordControl).setDeviceRecording(DEVICE, CHANNEL, false);
        verify(f.state).clearRecording(703L);
    }

    /** 从来没开录过的计划，在窗口外不该凭空发一条停止命令给设备。 */
    @Test
    void devicePlanThatNeverStartedIssuesNothingOutsideTheWindow() {
        DeviceFixture f = deviceFixture(devicePlan(704L, NEVER));
        when(f.state.isRecording(704L)).thenReturn(false);

        f.schedule.executeSchedule(TENANT);

        verifyNoInteractions(f.recordControl);
        verify(f.state, never()).markRecording(anyLong());
        verify(f.state, never()).clearRecording(anyLong());
    }

    /**
     * 下发失败时状态必须保持原样：翻了状态就等于宣布"设备已经在录"，
     * 下一轮不会重试，用户看到的是一个永远不录的启用计划。
     */
    @Test
    void failedCommandLeavesTheStateUntouchedSoTheNextRoundRetries() {
        DeviceFixture f = deviceFixture(devicePlan(705L, ALWAYS));
        when(f.state.isRecording(705L)).thenReturn(false);
        when(f.recordControl.setDeviceRecording(DEVICE, CHANNEL, true)).thenReturn(false, true);

        RecordScheduleResult failed = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 0, 1), failed);
        verify(f.state, never()).markRecording(anyLong());
        verify(f.state, never()).clearRecording(anyLong());

        RecordScheduleResult retried = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 1, 0, 0), retried);
        verify(f.recordControl, times(2)).setDeviceRecording(DEVICE, CHANNEL, true);
        verify(f.state).markRecording(705L);
    }

    @Test
    void failedStopKeepsRecordingStateUntilTheNextRoundSucceeds() {
        DeviceFixture f = deviceFixture(devicePlan(708L, NEVER));
        when(f.state.isRecording(708L)).thenReturn(true);
        when(f.recordControl.setDeviceRecording(DEVICE, CHANNEL, false)).thenReturn(false, true);

        RecordScheduleResult failed = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 0, 1), failed);
        verify(f.state, never()).clearRecording(anyLong());

        RecordScheduleResult retried = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 1, 0, 0), retried);
        verify(f.recordControl, times(2)).setDeviceRecording(DEVICE, CHANNEL, false);
        verify(f.state).clearRecording(708L);
    }

    @Test
    void cloudStartFailureIsCountedAndRetriedNextRound() {
        CloudFixture f = cloudFixture(ALWAYS);
        when(f.zlm.isRecording(f.node, "rtp", "0BADC0DE")).thenReturn(false);
        when(f.zlm.startRecord(f.node, "rtp", "0BADC0DE", "mp4", 3600)).thenReturn(false, true);

        RecordScheduleResult failed = f.schedule.executeSchedule(TENANT);
        RecordScheduleResult retried = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 0, 1), failed);
        assertEquals(new RecordScheduleResult(1, 1, 0, 0), retried);
        verify(f.zlm, times(2)).startRecord(f.node, "rtp", "0BADC0DE", "mp4", 3600);
    }

    @Test
    void cloudStopFailureIsCountedAndRetriedNextRound() {
        CloudFixture f = cloudFixture(NEVER);
        when(f.zlm.isRecording(f.node, "rtp", "0BADC0DE")).thenReturn(true);
        when(f.zlm.stopRecord(f.node, "rtp", "0BADC0DE")).thenReturn(false, true);

        RecordScheduleResult failed = f.schedule.executeSchedule(TENANT);
        RecordScheduleResult retried = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 0, 1), failed);
        assertEquals(new RecordScheduleResult(1, 1, 0, 0), retried);
        verify(f.zlm, times(2)).stopRecord(f.node, "rtp", "0BADC0DE");
    }

    @Test
    void cloudAlreadyRecordingIsANormalSkip() {
        CloudFixture f = cloudFixture(ALWAYS);
        when(f.zlm.isRecording(f.node, "rtp", "0BADC0DE")).thenReturn(true);

        RecordScheduleResult result = f.schedule.executeSchedule(TENANT);

        assertEquals(new RecordScheduleResult(1, 0, 1, 0), result);
        verify(f.zlm, never()).startRecord(any(), anyString(), anyString(), anyString(), anyInt());
        verify(f.zlm, never()).stopRecord(any(), anyString(), anyString());
    }

    private CloudFixture cloudFixture(String scheduleRule) {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
        StreamInfoManager streams = mock(StreamInfoManager.class);
        VideoRecordPlan plan = cloudPlan(709L);
        plan.setScheduleRule(scheduleRule);
        when(plans.listActivePlans()).thenReturn(List.of(plan));
        VideoMediaServerResultDTO node = new VideoMediaServerResultDTO();
        when(mediaServers.getVideoMediaServerResultDTO("zlm-a@1")).thenReturn(node);
        StreamInfo live = new StreamInfo();
        live.setApp("rtp");
        live.setStream("0BADC0DE");
        when(streams.get(DEVICE, CHANNEL, InviteSessionTypeEnum.PLAY.getValue()))
                .thenReturn(Optional.of(live));
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, zlm, immediateSupplierLock(), streams,
                mock(DeviceRecordStateManager.class), noLifecycleProvider(), noRecordControlProvider());
        return new CloudFixture(schedule, zlm, node);
    }

    private record CloudFixture(VideoRecordPlanScheduleService schedule,
                                ZlmMediaServerOpenAnyTenantService zlm,
                                VideoMediaServerResultDTO node) {
    }

    /**
     * 设备端录像由设备自己存盘，不经过流媒体节点。
     * 原来的实现在分支之前就要求 mediaIdentification，设备录像计划一律被挡在那里。
     */
    @Test
    void devicePlanNeitherNeedsNorTouchesAMediaServer() {
        VideoRecordPlan plan = devicePlan(706L, ALWAYS);
        plan.setMediaIdentification(null);
        DeviceFixture f = deviceFixture(plan);
        when(f.state.isRecording(706L)).thenReturn(false);
        when(f.recordControl.setDeviceRecording(DEVICE, CHANNEL, true)).thenReturn(true);

        f.schedule.executeSchedule(TENANT);

        verify(f.recordControl).setDeviceRecording(DEVICE, CHANNEL, true);
        verifyNoInteractions(f.mediaServers);
    }

    /** 没绑通道就不知道录哪一路，只能什么都不做。 */
    @Test
    void devicePlanWithoutChannelBindingIssuesNothing() {
        VideoRecordPlan plan = devicePlan(707L, ALWAYS);
        plan.setChannelIdentification(null);
        DeviceFixture f = deviceFixture(plan);

        f.schedule.executeSchedule(TENANT);

        verifyNoInteractions(f.recordControl);
    }

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";
    private static final String ALWAYS = "{\"type\":\"always\"}";
    /** days 为空的 weekly 规则永远不在窗口内，用来模拟窗口外的那一轮。 */
    private static final String NEVER = "{\"type\":\"weekly\",\"days\":[]}";

    private DeviceFixture deviceFixture(VideoRecordPlan plan) {
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        DeviceRecordStateManager state = mock(DeviceRecordStateManager.class);
        ChannelRecordControlService recordControl = mock(ChannelRecordControlService.class);
        VideoRecordPlanScheduleService schedule = new VideoRecordPlanScheduleServiceImpl(
                plans, mediaServers, mock(ZlmMediaServerOpenAnyTenantService.class),
                immediateSupplierLock(), mock(StreamInfoManager.class),
                state, noLifecycleProvider(), recordControlProvider(recordControl));
        when(plans.listActivePlans()).thenReturn(List.of(plan));
        return new DeviceFixture(schedule, mediaServers, state, recordControl);
    }

    private record DeviceFixture(VideoRecordPlanScheduleService schedule,
                                 VideoMediaServerService mediaServers,
                                 DeviceRecordStateManager state,
                                 ChannelRecordControlService recordControl) {
    }

    private VideoRecordPlan devicePlan(long id, String scheduleRule) {
        VideoRecordPlan plan = plan(id);
        plan.setPlanType(0);
        plan.setDeviceIdentification(DEVICE);
        plan.setChannelIdentification(CHANNEL);
        plan.setScheduleRule(scheduleRule);
        return plan;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ChannelRecordControlService> recordControlProvider(
            ChannelRecordControlService recordControl) {
        ObjectProvider<ChannelRecordControlService> provider = mock(ObjectProvider.class);
        lenient().when(provider.orderedStream())
                .thenAnswer(invocation -> java.util.stream.Stream.of(recordControl));
        return provider;
    }

    /** 本进程没有设备控制通道时的空 provider，语义与 {@link #noLifecycleProvider()} 一致。 */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<ChannelRecordControlService> noRecordControlProvider() {
        ObjectProvider<ChannelRecordControlService> provider = mock(ObjectProvider.class);
        lenient().when(provider.orderedStream()).thenReturn(java.util.stream.Stream.empty());
        return provider;
    }

    /**
     * 录像调度不依赖流生命周期服务时的空 provider。
     * ObjectProvider 的默认 mock 对 getIfAvailable() 返回 null，正是"未注入"的语义。
     */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<ChannelStreamLifecycleService> noLifecycleProvider() {
        ObjectProvider<ChannelStreamLifecycleService> provider = mock(ObjectProvider.class);
        // 调用方走的是 orderedStream().findFirst()：默认 mock 会返回 null 并在那里 NPE。
        // 返回空流才是"本进程没有可用的拉流通道"这一真实语义。
        lenient().when(provider.orderedStream()).thenReturn(java.util.stream.Stream.empty());
        return provider;
    }
}
