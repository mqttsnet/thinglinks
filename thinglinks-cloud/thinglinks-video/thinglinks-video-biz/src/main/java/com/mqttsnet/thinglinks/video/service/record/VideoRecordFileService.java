package com.mqttsnet.thinglinks.video.service.record;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordFile;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordUploadRetryResult;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * 录像文件业务接口。
 *
 * <p>提供录像文件的查询与持久化操作，支持按设备/通道维度
 * 或按 {@link VideoRecordPlanService 录像计划} 维度检索录像文件。
 * 继承 {@link SuperService} 获得通用 CRUD 能力。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 * @see VideoRecordFile
 * @see VideoRecordPlanService
 * @see SuperService
 */
public interface VideoRecordFileService extends SuperService<Long, VideoRecordFile> {

    /**
     * 根据设备国标编号和通道国标编号查询录像文件列表。
     *
     * @param deviceIdentification  设备国标编号（GB/T 28181 编码），不能为 {@code null}
     * @param channelIdentification 通道国标编号（GB/T 28181 编码），不能为 {@code null}
     * @return 匹配的 {@link VideoRecordFile} 列表，若无匹配记录则返回空列表
     */
    List<VideoRecordFile> listByDeviceAndChannel(String deviceIdentification, String channelIdentification);

    /**
     * 根据录像计划 ID 查询关联的录像文件列表。
     *
     * @param planId 录像计划主键 ID，不能为 {@code null}
     * @return 该计划下的 {@link VideoRecordFile} 列表，若无匹配记录则返回空列表
     * @see VideoRecordPlanService
     */
    List<VideoRecordFile> listByPlanId(Long planId);

    /**
     * 保存录像文件信息。
     *
     * <p>将录像文件元数据持久化到数据库，包括文件路径、时长、
     * 关联设备/通道等信息。</p>
     *
     * @param recordFile 待保存的 {@link VideoRecordFile} 实体，不能为 {@code null}
     */
    void saveRecordFile(VideoRecordFile recordFile);

    /**
     * 根据设备、通道和日期查询录像文件列表。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param date                  查询日期
     * @return 该日期内的录像文件列表，按开始时间升序排列
     */
    List<VideoRecordFile> listByDate(String deviceIdentification, String channelIdentification, LocalDate date);

    /**
     * 查询指定月份内有录像数据的日期列表。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param month                 查询月份
     * @return 有录像的日期列表
     */
    List<LocalDate> getRecordDates(String deviceIdentification, String channelIdentification, YearMonth month);

    /**
     * 根据录像文件 ID 获取 OSS 播放/下载 URL。
     * <p>通过 {@code FileFacade} 查询 base 服务获取文件 URL。</p>
     *
     * @param recordFileId 录像文件主键 ID
     * @return 文件的 OSS URL；若文件不存在或无 fileId 则返回 {@code null}
     */
    String getFileUrl(Long recordFileId);

    /**
     * 清理过期录像文件。
     * <p>
     * 根据关联录像计划的 retentionDays，将超过保留天数的录像文件
     * 标记为已过期（fileStatus=2），并删除 OSS 文件。
     * 无关联计划的文件不处理。
     * </p>
     *
     * @param tenantId 租户ID
     * @return 清理的文件数量
     */
    RecordCleanupResult cleanExpiredFiles(Long tenantId);

    /**
     * 清理不属于任何计划的过期录像。
     * <p>
     * {@code plan_id} 为空的录像是彻底的孤儿：{@link #cleanExpiredFiles} 按计划遍历，永远选不中它们；
     * 回放页按设备+通道等值查，也不一定看得到。不单独收的话，库里的行和对象存储上的文件双双永久泄漏。
     * <p>与按计划清理挂同一个调度任务，但结果分开统计——那个方法的 {@code processed} 是计划条数。
     *
     * @param tenantId 租户ID
     * @return 本轮孤儿清理结果
     */
    RecordCleanupResult cleanExpiredOrphanFiles(Long tenantId);

    /**
     * 把一段录像从流媒体节点搬到对象存储，返回 base 侧的 fileId。
     * <p>
     * 首次录像结束时由 Hook 链路调用，补传任务失败重来时调的也是这个方法，两条路径共用同一份实现。
     * 失败一律抛异常，由调用方决定记录还是重试——返回 null 表示失败会让"节点没这个文件"和
     * "上传接口没回 id"变成同一种结果，排障时分不开。
     *
     * @param mediaIdentification 流媒体节点标识，按它现查节点地址，不用调用方缓存的地址
     * @param zlmRecordUrl        节点回调里的录像相对路径
     * @param fileName            录像文件名，仅用于日志与临时文件命名
     * @param expectedSize        节点声明的字节数，用于校验下回来的确实是这段录像；为空则跳过该校验
     * @return 上传后的 fileId，非空
     */
    Long uploadRecordToStorage(String mediaIdentification, String zlmRecordUrl, String fileName,
                               Long expectedSize);

    /**
     * 删除流媒体节点上的本地副本，并把结果写回该行的 extend_params。
     * <p>
     * <b>只在确认 fileId 已经落库之后调用。</b>对象存储那份是权威副本，节点本地那份是中间产物；
     * 顺序反了就是在没有备份的情况下删原件。
     * <p>删除失败不抛异常：录像本身已经安全，本地多占一段磁盘不值得让上层流程失败。
     *
     * @param recordFileId        录像记录主键
     * @param mediaIdentification 流媒体节点标识
     * @param app                 应用名
     * @param stream              流标识
     * @param zlmRecordUrl        节点回调里的录像相对路径
     * @return true=节点确认删除成功
     */
    boolean deleteLocalRecordAndMark(Long recordFileId, String mediaIdentification,
                                     String app, String stream, String zlmRecordUrl);

    /**
     * 补传本租户上传失败的录像。
     * <p>
     * 选取 {@code file_id} 为空且仍在补传窗口内的记录，逐条重新下载并上传，成功后回填 fileId
     * 并删除节点本地副本。每条记录按指数退避控制重试节奏，超出窗口的不再选取——那时候节点上的
     * 文件多半已经被它自己的保留策略清掉了，再重试只是每轮都失败一次。
     *
     * @param tenantId 租户ID
     * @return 本轮补传结果
     */
    RecordUploadRetryResult retryPendingUploads(Long tenantId);
}
