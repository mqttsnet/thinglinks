package com.mqttsnet.thinglinks.protocol.enumeration;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 物模型查询(model/query)响应状态枚举。
 *
 * <p>不复用 {@link MqttProtocolTopoStatusEnum}:后者只有成功 / 失败两态,
 * 而设备侧对"无权"与"快照不存在"的处置完全不同 ── 前者不该重试,后者应等
 * {@code model/changed} 通知后再拉。
 *
 * @author mqttsnet
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
@Schema(title = "ProductModelQueryStatusEnum", description = "物模型查询响应状态枚举")
public enum ProductModelQueryStatusEnum {

    /**
     * 成功。
     */
    SUCCESS(0, "success"),

    /**
     * 无权:请求的产品既不是发起设备自身的产品,也不是其任一子设备的产品。
     */
    FORBIDDEN(1, "forbidden"),

    /**
     * 快照不存在:该 (产品标识, 版本序号) 没有已发布的物模型快照。
     */
    SNAPSHOT_NOT_FOUND(2, "snapshot not found"),

    /**
     * 参数非法:产品标识 / 版本序号无法解析,或 serviceOffset 越界。
     */
    INVALID_PARAM(3, "invalid param"),

    /**
     * 版本未发布:该版本是草稿,从未发布过,不能下发给设备。
     */
    VERSION_NOT_PUBLISHED(4, "version not published"),
    ;

    private Integer value;
    private String desc;
}
