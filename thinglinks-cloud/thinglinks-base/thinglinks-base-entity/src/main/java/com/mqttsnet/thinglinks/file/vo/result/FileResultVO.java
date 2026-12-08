package com.mqttsnet.thinglinks.file.vo.result;

import com.mqttsnet.thinglinks.file.enumeration.FileStorageType;
import com.mqttsnet.thinglinks.model.enumeration.base.FileType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;

/**
 * <p>
 * 实体类
 * 增量文件上传日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-06-30
 * @create [2021-06-30] [mqttsnet] [初始创建]
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = false)
@Builder
@Schema(title = "FileFileResultVO", description = "增量文件上传日志")
public class FileResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 业务类型
     */
    @Schema(description = "业务类型")
    private String bizType;
    /**
     * 文件类型
     */
    @Schema(description = "文件类型")
    private FileType fileType;
    /**
     * 存储类型
     * LOCAL MIN_IO ALI_OSS QINIU_OSS HUAWEI_OSS
     */
    @Schema(description = "存储类型")
    private FileStorageType storageType;
    /**
     * 桶
     */
    @Schema(description = "桶")
    private String bucket;
    /**
     * 文件相对地址
     */
    @Schema(description = "文件相对地址")
    private String path;
    /**
     * 文件访问地址
     * 当bucket设置为私有桶时，可能无法访问
     */
    @Schema(description = "文件访问地址")
    private String url;
    /**
     * 唯一文件名
     */
    @Schema(description = "唯一文件名")
    private String uniqueFileName;
    /**
     * 文件md5
     */
    @Schema(description = "文件md5")
    private String fileMd5;

    /**
     * 文件SHA256
     */
    @Schema(description = "文件SHA256")
    private String fileSha256;
    /**
     * 原始文件名
     */
    @Schema(description = "原始文件名")
    private String originalFileName;
    /**
     * 文件类型
     */
    @Schema(description = "文件类型")
    private String contentType;
    /**
     * 后缀
     */
    @Schema(description = "后缀")
    private String suffix;
    /**
     * 大小
     */
    @Schema(description = "大小")
    private Long size;

    @Schema(description = "主键")
    private Long id;

    @Schema(description = "租户ID")
    private Long tenantId;
}
