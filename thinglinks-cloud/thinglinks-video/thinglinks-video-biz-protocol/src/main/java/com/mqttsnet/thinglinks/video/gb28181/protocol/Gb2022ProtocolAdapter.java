package com.mqttsnet.thinglinks.video.gb28181.protocol;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import org.springframework.stereotype.Component;

/**
 * GB/T 28181-2022 协议版本适配器。
 * 仅覆盖相对 2016 基线已验证存在差异的 XML 构建行为。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @see GbProtocolAdapter
 * @see GbProtocolVersionEnum#GB2022
 * @since 2026-03-30
 */
@Component
public final class Gb2022ProtocolAdapter implements GbProtocolAdapter {

    private static final String ENCODING = "UTF-8";

    @Override
    public GbProtocolVersionEnum getVersion() {
        return GbProtocolVersionEnum.GB2022;
    }

    @Override
    public String getEncoding() {
        return ENCODING;
    }

    @Override
    public String buildBusinessGroupCatalogQueryXml(String sn, String deviceIdentification,
                                                    String businessGroupId) {
        return """
                %s
                <Query>
                    <CmdType>Catalog</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <BusinessGroupID>%s</BusinessGroupID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification, businessGroupId);
    }

    @Override
    public String buildRecordInfoQueryXml(String sn, String deviceIdentification, String channelIdentification,
                                          String startTime, String endTime, String recordType) {
        return buildRecordInfoQueryXml(sn, deviceIdentification, channelIdentification,
                startTime, endTime, 0, recordType);
    }

    @Override
    public String buildRecordInfoQueryXml(String sn, String deviceIdentification,
                                          String channelIdentification,
                                          String startTime, String endTime,
                                          int secrecy, String recordType) {
        GbProtocolAdapter.validateRecordSecrecy(secrecy);
        String type = GbProtocolAdapter.normalizeRecordType(recordType);
        return """
                %s
                <Query>
                    <CmdType>RecordInfo</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <StartTime>%s</StartTime>
                    <EndTime>%s</EndTime>
                    <Secrecy>%d</Secrecy>
                    <Type>%s</Type>
                </Query>
                """.formatted(xmlDeclaration(), escapeXmlText(sn),
                escapeXmlText(channelIdentification), escapeXmlText(startTime),
                escapeXmlText(endTime), secrecy, type);
    }

    @Override
    public String buildRecordStatusSubscribeXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>RecordStatus</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }
}
