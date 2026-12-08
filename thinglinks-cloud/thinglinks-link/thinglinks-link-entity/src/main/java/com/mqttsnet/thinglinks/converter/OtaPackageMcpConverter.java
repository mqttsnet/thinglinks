package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.ota.dto.OtaUpgradesResultDTO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;

/**
 * Description:
 * OTA 升级包 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p><b>{@code fileLocation} 一定不能带出来</b>：那是升级包的内部存储位置。
 * 模型拿到它对诊断毫无帮助，却很可能当成可下载链接复述给用户。
 * {@code signMethod} 与 {@code customInfo} 同理省略——签名方式属于分发实现细节。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class OtaPackageMcpConverter {

    private OtaPackageMcpConverter() {
    }

    public static OtaPackageMcpResultVO toMcp(OtaUpgradesResultDTO pkg) {
        if (pkg == null) {
            return null;
        }
        return OtaPackageMcpResultVO.builder()
                .packageId(pkg.getId())
                .packageName(pkg.getPackageName())
                .packageType(pkg.getPackageType())
                .packageTypeDesc(code(pkg.getPackageType()))
                .productIdentification(pkg.getProductIdentification())
                .version(pkg.getVersion())
                .productVersionNo(pkg.getProductVersionNo())
                .status(pkg.getStatus())
                .statusDesc(code(pkg.getStatus()))
                .description(pkg.getDescription())
                .createdTime(pkg.getCreatedTime())
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
