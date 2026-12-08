package com.mqttsnet.thinglinks.video.gb28181.protocol;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import org.springframework.stereotype.Component;

/**
 * Description:
 * GB/T 28181-2016 协议版本适配器。
 * 按照 GB/T 28181-2016 标准构建 SIP 消息中的 XML 内容，
 * 大多数现有设备仍使用此版本。使用 GB2312 字符编码。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @see GbProtocolAdapter
 * @see GbProtocolVersionEnum#GB2016
 * @since 2026-03-30
 */
@Component
public final class Gb2016ProtocolAdapter implements GbProtocolAdapter {

    private static final String ENCODING = "GB2312";

    @Override
    public GbProtocolVersionEnum getVersion() {
        return GbProtocolVersionEnum.GB2016;
    }

    @Override
    public String getEncoding() {
        return ENCODING;
    }
}
