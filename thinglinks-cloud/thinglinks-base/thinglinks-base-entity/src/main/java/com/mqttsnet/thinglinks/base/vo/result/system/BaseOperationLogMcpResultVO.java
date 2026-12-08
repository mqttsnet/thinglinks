package com.mqttsnet.thinglinks.base.vo.result.system;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * <p>
 * 单条操作记录，供当前用户自查
 * </p>
 * 白名单式裁剪：不含 {@code classPath} / {@code actionMethod} / {@code ua}（内部实现细节与长文本），
 * 也不含 {@code BaseOperationLogExt} 的 params / result / exDetail——那三个字段装的是完整
 * 请求参数与返回值，可能带口令、令牌与他人数据。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseOperationLogMcpResultVO", description = "操作记录")
public class BaseOperationLogMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 枚举取 code 存 String：本类不实现 {@code EchoVO}，回显走就地替换，
     * 枚举字段接不住替换进来的中文标签
     */
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.LogType)
    @Schema(description = "日志类型，已回显为中文名称")
    private String type;

    /**
     * 操作人。自查场景下恒为本人、看着冗余，但审计场景（谁改的）它就是答案本身，
     * 两个工具共用这个记录结构，所以放在这里
     */
    /**
     * 由 {@code created_by} 翻译而来，不是表上的 {@code user_name}（那个字段平台没写过值）。
     * 员工主数据里查不到这个 userId 时为空——此时说明这个人已经不在员工表里了，不要当成「没人操作」
     */
    @Schema(description = "操作人姓名；员工主数据里查不到时为空")
    private String userName;

    @Schema(description = "操作描述")
    private String description;

    @Schema(description = "请求地址")
    private String requestUri;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Global.httpMethod)
    @Schema(description = "请求类型，已回显为中文名称")
    private String httpMethod;

    /**
     * 时间窗过滤与倒序排序都用它
     */
    @Schema(description = "操作开始时间")
    private LocalDateTime startTime;

    @Schema(description = "耗时(毫秒)")
    private Long consumingTime;

    @Schema(description = "操作IP")
    private String requestIp;

    @Schema(description = "回显结果集合(字典 / 用户 / 组织等翻译值)")
    private Map<String, Object> echoMap;
}
