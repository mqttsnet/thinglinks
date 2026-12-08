package com.mqttsnet.thinglinks.productversion.util;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.context.ContextConstants;

/**
 * 产品物模型版本化时序超表命名工具，拼 {@code productType_productIdentification_versionNo_serviceCode}。
 *
 * <p><b>版本号是必需的</b>：发布编排建表时用的一直是四段带版本命名，库里只存在带版本的超表。
 * versionNo 来源可能是 product.activeVersionNo 或 device.boundProductVersionNo，故参数名通用；
 * 拿不到版本号时直接报错，而不是回落到一个必然不存在的三段命名。
 *
 * @author mqttsnet
 */
public final class ProductTdsNamer {

    private ProductTdsNamer() {
    }

    /**
     * 拼 super table 名。versionNo 为空时走老命名(无版本)。
     *
     * @param productType           产品类型
     * @param productIdentification 产品标识
     * @param versionNo             版本号,为空时走无版本老命名
     * @param serviceCode           服务码
     * @return super table 表名
     */
    public static String superTableName(String productType,
                                        String productIdentification,
                                        String versionNo,
                                        String serviceCode) {
        if (StrUtil.isBlank(versionNo)) {
            // 库里只存在带版本号的超表（发布编排建表时传的是 targetVersion），
            // 回落到无版本命名必然拼出一张不存在的表：写入报「表不存在」、查询静默返回空。
            // 与其让调用方对着一张空结果发懵，不如在拼名字这一步就把缺失的版本号说清楚。
            throw BizException.wrap(StrUtil.format(
                "无法定位时序超表：产品 {} 的服务 {} 缺少版本号，请检查设备绑定版本或产品激活版本",
                productIdentification, serviceCode));
        }
        return productType + ContextConstants.UNDERLINE + productIdentification + ContextConstants.UNDERLINE + versionNo + ContextConstants.UNDERLINE + serviceCode;
    }
}
