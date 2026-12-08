package com.mqttsnet.thinglinks.video.service.record.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.lock.LockRunResult;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.file.facade.FileFacade;
import com.mqttsnet.thinglinks.video.dto.record.VideoRecordFileExtendParams;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordFile;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.manager.record.VideoRecordFileManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordUploadRetryResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerResultVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 录像补传与本地回收。
 * <p>这条链路的两个危险点都在这里钉住：本地副本只能在对象存储那份确认之后删，
 * 以及删除路径必须精确到文件——退化成删目录会连带删掉同一天里还没上传的分片。
 */
class RecordUploadRetryTest {

    private static final long TENANT = 41L;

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

    // ==================== 相对路径收敛 ====================

    @Test
    void periodKeepsDateAndFileName() {
        assertEquals("2026-09-09/10-00-00.mp4",
                VideoRecordFileServiceImpl.toRecordPeriod("record/live/stream-a/2026-09-09/10-00-00.mp4"));
    }

    @Test
    void periodDropsQueryString() {
        assertEquals("2026-09-09/10-00-00.mp4",
                VideoRecordFileServiceImpl.toRecordPeriod("record/live/s/2026-09-09/10-00-00.mp4?token=x"));
    }

    /**
     * 倒数第二段不是日期就返回 null。这一条是本次改动里最要紧的守卫：
     * 一旦这里放行一个目录级路径，节点会把那一整天的录像删掉，包括还没上传的分片。
     */
    @Test
    void periodRefusesPathWithoutDateSegment() {
        assertNull(VideoRecordFileServiceImpl.toRecordPeriod("record/live/stream-a/10-00-00.mp4"));
        assertNull(VideoRecordFileServiceImpl.toRecordPeriod("10-00-00.mp4"));
        assertNull(VideoRecordFileServiceImpl.toRecordPeriod(""));
        assertNull(VideoRecordFileServiceImpl.toRecordPeriod(null));
    }

    // ==================== 下载路径推导 ====================

    /**
     * 回调里的 url 相对录像目录，HTTP 服务的根是上一层，差的那一层要按节点配置算出来。
     * 算错的后果不是下载失败那么轻——节点对不存在的路径回 200 多字节的 HTML 404 页，
     * 拿它当录像传上去，元数据全对、内容是错的。
     */
    @Test
    void recordPathPrefixIsDerivedFromNodeConfig() {
        assertEquals("record",
                VideoRecordFileServiceImpl.relativizePath("./www", "./www/record/"));
        assertEquals("record",
                VideoRecordFileServiceImpl.relativizePath("/opt/media/www", "/opt/media/www/record"));
    }

    /** 两个目录没有包含关系时不能瞎拼前缀，返回空让调用方原样下载。 */
    @Test
    void recordPathPrefixIsEmptyWhenPathsAreUnrelated() {
        assertNull(VideoRecordFileServiceImpl.relativizePath("./www", "/data/record"));
        assertNull(VideoRecordFileServiceImpl.relativizePath(null, "./www/record"));
        assertNull(VideoRecordFileServiceImpl.relativizePath("./www", null));
    }

    /** 存放目录就是 HTTP 根时没有前缀可加。 */
    @Test
    void recordPathPrefixIsEmptyWhenSaveDirIsTheRoot() {
        assertEquals("", VideoRecordFileServiceImpl.relativizePath("./www", "./www/"));
    }

    // ==================== 补传 ====================

    @Test
    void retrySkipsRowsStillInBackoff() {
        Fixture f = fixture();
        VideoRecordFile row = pendingRow(9001L);
        row.setExtendParams(VideoRecordFileExtendParams.builder()
                .zlmRecordUrl("record/live/s/2026-09-09/10-00-00.mp4")
                .nextRetryTime(System.currentTimeMillis() + 600_000L)
                .build()
                .toJsonString());
        when(f.files.list(anyWrapper())).thenReturn(List.of(row));

        RecordUploadRetryResult result = f.service.retryPendingUploads(TENANT);

        assertEquals(new RecordUploadRetryResult(0, 0, 0, 0), result);
        verifyNoInteractions(f.mediaServers);
        verify(f.files, never()).updateById(any());
    }

    /** 老数据没有相对路径，补传无从下手：记明原因并退避，不能每轮都去敲一次流媒体节点。 */
    @Test
    void retryWithoutRecordUrlNeverTouchesTheMediaNode() {
        Fixture f = fixture();
        when(f.files.list(anyWrapper())).thenReturn(List.of(pendingRow(9002L)));

        RecordUploadRetryResult result = f.service.retryPendingUploads(TENANT);

        assertEquals(new RecordUploadRetryResult(1, 0, 1, 0), result);
        verifyNoInteractions(f.mediaServers);
        VideoRecordFileExtendParams written = capturedExtendParams(f);
        assertEquals("MISSING_RECORD_URL", written.getUploadLastErrorType());
        assertEquals(1, written.getUploadRetryCount());
        assertNotNull(written.getNextRetryTime());
    }

    /** 失败不能碰 fileId：一旦写了状态，这行就再也不会被下一轮选中，录像等于丢了。 */
    @Test
    void retryFailureWritesBackoffAndLeavesFileIdEmpty() {
        Fixture f = fixture();
        VideoRecordFile row = pendingRow(9003L);
        row.setExtendParams(withUrl(2));
        when(f.files.list(anyWrapper())).thenReturn(List.of(row));
        when(f.mediaServers.getOneByMediaIdentification("media-a"))
                .thenThrow(new IllegalStateException("synthetic node failure"));

        RecordUploadRetryResult result = f.service.retryPendingUploads(TENANT);

        assertEquals(new RecordUploadRetryResult(1, 0, 1, 0), result);
        VideoRecordFile patch = capturedPatch(f);
        assertNull(patch.getFileId());
        assertNull(patch.getFileStatus());
        VideoRecordFileExtendParams written = VideoRecordFileExtendParams.fromJson(patch.getExtendParams());
        assertEquals(3, written.getUploadRetryCount());
        assertEquals("IllegalStateException", written.getUploadLastErrorType());
    }

    /**
     * 节点对不存在的路径回 200 字节上下的 HTML 404 页，而 writeBody 不看状态码。
     * 不校验的话那张错误页会被当成录像传上对象存储，紧接着本地真文件就被删掉——
     * 元数据、时长、大小全是对的，坏的只有内容本身，直到有人去点播才发现。
     */
    @Test
    void uploadRefusesWhenNodeAnswersWithAnError() {
        Fixture f = fixture();
        when(f.mediaServers.getOneByMediaIdentification("media-a")).thenReturn(mediaServer());

        // 127.0.0.1:1 上没有服务，下载必然失败；这里要的是"失败必须抛出"而不是静默返回
        VideoMediaServerResultVO unreachable = mediaServer();
        unreachable.setHttpPort(1);
        when(f.mediaServers.getOneByMediaIdentification("media-dead")).thenReturn(unreachable);

        assertThrows(RuntimeException.class, () -> f.service.uploadRecordToStorage(
                "media-dead", "record/live/s/2026-09-09/10-00-00.mp4", "10-00-00.mp4", 1301601L));
    }

    // ==================== 本地回收 ====================

    /** 节点不支持删除时保持沉默：录像已经安全，本地多占一段磁盘不值得抛异常。 */
    @Test
    void localDeleteIsSkippedWhenNodeCannotDelete() {
        Fixture f = fixture();
        MediaNodeService node = mock(MediaNodeService.class);
        when(node.supports(MediaServerCapabilityEnum.RECORD_DELETE)).thenReturn(false);
        when(f.mediaServers.getOneByMediaIdentification("media-a")).thenReturn(mediaServer());
        when(f.nodeFactory.getService(any())).thenReturn(node);
        when(f.files.getById(9004L)).thenReturn(pendingRow(9004L));

        boolean deleted = f.service.deleteLocalRecordAndMark(9004L, "media-a", "live", "stream-a",
                "record/live/stream-a/2026-09-09/10-00-00.mp4");

        assertFalse(deleted);
        verify(node, never()).deleteRecordFile(any(), anyString(), anyString(), anyString());
    }

    @Test
    void localDeletePassesFileLevelPeriodAndMarksTheRow() {
        Fixture f = fixture();
        MediaNodeService node = mock(MediaNodeService.class);
        when(node.supports(MediaServerCapabilityEnum.RECORD_DELETE)).thenReturn(true);
        when(node.deleteRecordFile(any(), eq("live"), eq("stream-a"), eq("2026-09-09/10-00-00.mp4")))
                .thenReturn(true);
        when(f.mediaServers.getOneByMediaIdentification("media-a")).thenReturn(mediaServer());
        when(f.nodeFactory.getService(any())).thenReturn(node);
        when(f.files.getById(9005L)).thenReturn(pendingRow(9005L));

        boolean deleted = f.service.deleteLocalRecordAndMark(9005L, "media-a", "live", "stream-a",
                "record/live/stream-a/2026-09-09/10-00-00.mp4");

        assertTrue(deleted);
        assertTrue(capturedExtendParams(f).getLocalFileDeleted());
    }

    // ==================== 孤儿清理 ====================

    /**
     * plan_id 为空的行不属于任何计划，按计划遍历的分支永远选不中。
     * 不收的话库里的行和对象存储上的文件双双永久泄漏，而且没有任何页面入口能删掉它们。
     */
    @Test
    void orphanSweepDeletesStoredFilesThenMarksExpired() {
        Fixture f = fixture();
        VideoRecordFile orphan = pendingRow(9101L);
        orphan.setFileId(777L);
        when(f.files.list(anyWrapper())).thenReturn(List.of(orphan));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.success(true));
        when(f.files.update(any(VideoRecordFile.class), any())).thenReturn(true);

        RecordCleanupResult result = f.service.cleanExpiredOrphanFiles(TENANT);

        assertEquals(1, result.cleaned());
        assertEquals(0, result.failed());
        verify(f.fileFacade).deleteByIds(List.of(777L));
    }

    /** 对象存储删失败时不能算成功：这一轮要记 failed，让下一轮还能选中重来。 */
    @Test
    void orphanSweepCountsStorageFailure() {
        Fixture f = fixture();
        VideoRecordFile orphan = pendingRow(9102L);
        orphan.setFileId(778L);
        when(f.files.list(anyWrapper())).thenReturn(List.of(orphan));
        when(f.fileFacade.deleteByIds(any())).thenReturn(R.success(false));
        when(f.files.update(any(VideoRecordFile.class), any())).thenReturn(true);

        RecordCleanupResult result = f.service.cleanExpiredOrphanFiles(TENANT);

        assertEquals(1, result.failed());
    }

    // ==================== 夹具 ====================

    private record Fixture(VideoRecordFileServiceImpl service,
                           VideoRecordFileManager files,
                           VideoMediaServerService mediaServers,
                           MediaNodeServiceFactory nodeFactory,
                           FileFacade fileFacade) {
    }

    private Fixture fixture() {
        VideoRecordFileManager files = mock(VideoRecordFileManager.class);
        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory nodeFactory = mock(MediaNodeServiceFactory.class);
        FileFacade fileFacade = mock(FileFacade.class);
        VideoRecordFileServiceImpl service = new VideoRecordFileServiceImpl(
                fileFacade, mock(VideoRecordPlanService.class),
                mediaServers, nodeFactory, realisticLock());
        ReflectionTestUtils.setField(service, "superManager", files);
        lenient().when(files.updateById(any())).thenReturn(true);
        return new Fixture(service, files, mediaServers, nodeFactory, fileFacade);
    }

    /**
     * 按 {@code LockRunResult} 的真实语义建替身：业务抛异常时 locked 也是 false，
     * 只有 exception 非空能把"没抢到锁"和"执行失败"分开。产线代码正是靠这一点区分的。
     */
    private DistributedLock realisticLock() {
        DistributedLock lock = mock(DistributedLock.class);
        lenient().when(lock.tryLockAndRun(anyString(), anyLong(), eq(TimeUnit.SECONDS), any(Supplier.class)))
                .thenAnswer(invocation -> {
                    try {
                        return LockRunResult.buildSuccess(invocation.<Supplier<?>>getArgument(3).get());
                    } catch (Throwable businessFailure) {
                        return LockRunResult.buildError(businessFailure);
                    }
                });
        return lock;
    }

    private VideoRecordFile pendingRow(long id) {
        VideoRecordFile row = new VideoRecordFile();
        row.setId(id);
        row.setFileName("10-00-00.mp4");
        row.setApp("live");
        row.setStreamIdentification("stream-a");
        row.setMediaIdentification("media-a");
        row.setFileStatus(0);
        row.setCreatedTime(LocalDateTime.now().minusHours(1));
        return row;
    }

    private String withUrl(int retryCount) {
        return VideoRecordFileExtendParams.builder()
                .zlmRecordUrl("record/live/stream-a/2026-09-09/10-00-00.mp4")
                .uploadRetryCount(retryCount)
                .build()
                .toJsonString();
    }

    private VideoMediaServerResultVO mediaServer() {
        VideoMediaServerResultVO vo = new VideoMediaServerResultVO();
        vo.setHost("127.0.0.1");
        vo.setHttpPort(80);
        vo.setType("ZLM");
        return vo;
    }

    private VideoRecordFile capturedPatch(Fixture f) {
        ArgumentCaptor<VideoRecordFile> captor = ArgumentCaptor.forClass(VideoRecordFile.class);
        verify(f.files).updateById(captor.capture());
        return captor.getValue();
    }

    private VideoRecordFileExtendParams capturedExtendParams(Fixture f) {
        return VideoRecordFileExtendParams.fromJson(capturedPatch(f).getExtendParams());
    }

    @SuppressWarnings("unchecked")
    private static Wrapper<VideoRecordFile> anyWrapper() {
        return any(Wrapper.class);
    }
}
