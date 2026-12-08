package com.mqttsnet.thinglinks.video.gb28181.protocol;

import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.util.List;
import java.util.Set;

/**
 * Description:
 * GB/T 28181 协议版本适配器接口。
 * 处理不同协议版本（2016/2022）之间的 SIP 消息构建和解析差异，
 * 业务层通过此接口统一操作，无需关心具体版本。
 * <p>
 * GB2022 相对 GB2016 的主要扩展：
 * <ul>
 *   <li>目录查询支持 BusinessGroup 业务分组过滤</li>
 *   <li>录像查询支持按类型过滤（alarm/manual/all）</li>
 *   <li>订阅机制增强，支持录像状态订阅</li>
 *   <li>通道编码语义扩展</li>
 *   <li>NOTIFY 推送支持目录变更增量通知</li>
 *   <li>告警查询支持更细粒度的类型过滤</li>
 *   <li>配置下载支持更多配置类型</li>
 * </ul>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @see Gb2016ProtocolAdapter
 * @see Gb2022ProtocolAdapter
 * @see GbProtocolVersionEnum
 * @since 2026-03-30
 */
public interface GbProtocolAdapter {

    /**
     * 获取当前适配器对应的协议版本
     *
     * @return 协议版本枚举 {@link GbProtocolVersionEnum}
     */
    GbProtocolVersionEnum getVersion();

    /**
     * 获取当前适配器使用的 XML 编码字符集
     *
     * @return 字符集名称（GB2312 或 UTF-8）
     */
    default String getEncoding() {
        return "GB2312";
    }

    /**
     * 构建与当前适配器编码一致的 XML 声明。
     *
     * @return XML 声明行
     */
    default String xmlDeclaration() {
        return "<?xml version=\"1.0\" encoding=\"" + getEncoding() + "\"?>";
    }

    // ======================== 查询类 XML 构建 ========================

    /**
     * 构建设备目录查询 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 目录查询 XML 字符串
     */
    default String buildCatalogQueryXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>Catalog</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    /**
     * 构建我方作为下级平台时返回给上级的目录应答。
     *
     * <p>{@code sumNum} 是本次查询的完整结果数，{@code items} 只包含当前分包。所有文本节点
     * 在适配器内统一转义，调用方不得自行拼接 XML；XML 声明和最终消息字节编码都应使用同一个
     * {@link #getEncoding()}。</p>
     */
    default String buildCatalogResponseXml(String sn,
                                           String deviceIdentification,
                                           int sumNum,
                                           List<CatalogItem> items) {
        List<CatalogItem> safeItems = items == null
                ? List.of()
                : items.stream().filter(java.util.Objects::nonNull).toList();
        if (sumNum < 0 || sumNum < safeItems.size()) {
            throw new IllegalArgumentException("Catalog SumNum cannot be smaller than the current packet");
        }

        StringBuilder xml = new StringBuilder(512 + safeItems.size() * 512);
        xml.append(xmlDeclaration()).append("\r\n")
                .append("<Response>\r\n")
                .append("<CmdType>Catalog</CmdType>\r\n");
        appendXmlElement(xml, "SN", sn);
        appendXmlElement(xml, "DeviceID", deviceIdentification);
        appendXmlElement(xml, "SumNum", sumNum);
        xml.append("<DeviceList Num=\"").append(safeItems.size()).append("\">\r\n");
        for (CatalogItem item : safeItems) {
            xml.append("<Item>\r\n");
            appendXmlElement(xml, "DeviceID", item.deviceId());
            appendXmlElement(xml, "Name", item.name());
            appendOptionalXmlElement(xml, "Manufacturer", item.manufacturer());
            appendOptionalXmlElement(xml, "Model", item.model());
            appendOptionalXmlElement(xml, "CivilCode", item.civilCode());
            appendOptionalXmlElement(xml, "Address", item.address());
            appendXmlElement(xml, "Parental", item.parental() == null ? 0 : item.parental());
            appendOptionalXmlElement(xml, "ParentID", item.parentId());
            appendXmlElement(xml, "SafetyWay", 0);
            appendXmlElement(xml, "RegisterWay", item.registerWay() == null ? 1 : item.registerWay());
            appendXmlElement(xml, "Secrecy", item.secrecy() == null ? 0 : item.secrecy());
            appendOptionalXmlElement(xml, "Status", item.status());
            appendOptionalXmlElement(xml, "Longitude", item.longitude());
            appendOptionalXmlElement(xml, "Latitude", item.latitude());
            xml.append("</Item>\r\n");
        }
        return xml.append("</DeviceList>\r\n")
                .append("</Response>\r\n")
                .toString();
    }

    private void appendXmlElement(StringBuilder xml, String name, Object value) {
        xml.append('<').append(name).append('>')
                .append(escapeXmlText(value == null ? "" : String.valueOf(value)))
                .append("</").append(name).append(">\r\n");
    }

    private void appendOptionalXmlElement(StringBuilder xml, String name, Object value) {
        if (value != null && !String.valueOf(value).isBlank()) {
            appendXmlElement(xml, name, value);
        }
    }

    private void appendStrictXmlElement(StringBuilder xml, String name, Object value) {
        xml.append('<').append(name).append('>')
                .append(strictEscapeXmlText(value == null ? "" : String.valueOf(value)))
                .append("</").append(name).append(">\r\n");
    }

    private void appendOptionalStrictXmlElement(StringBuilder xml, String name, Object value) {
        if (value != null && !String.valueOf(value).isBlank()) {
            appendStrictXmlElement(xml, name, value);
        }
    }

    /** One channel item in a Catalog response packet. */
    record CatalogItem(String deviceId,
                       String name,
                       String manufacturer,
                       String model,
                       String civilCode,
                       String address,
                       String parentId,
                       Integer parental,
                       Integer registerWay,
                       Integer secrecy,
                       String status,
                       BigDecimal longitude,
                       BigDecimal latitude) {
    }

    /**
     * 构建业务分组目录查询 XML（GB2022 新增）。
     * GB2016 不支持此功能，默认回退到普通目录查询。
     *
     * @param sn              命令序列号
     * @param deviceIdentification        目标设备国标编号
     * @param businessGroupId 业务分组编号（GB2022 新增字段）
     * @return 带 BusinessGroup 过滤的目录查询 XML 字符串
     */
    default String buildBusinessGroupCatalogQueryXml(String sn, String deviceIdentification, String businessGroupId) {
        return buildCatalogQueryXml(sn, deviceIdentification);
    }

    /**
     * 构建设备信息查询 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 设备信息查询 XML 字符串
     */
    default String buildDeviceInfoQueryXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>DeviceInfo</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    /**
     * 构建设备状态查询 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 设备状态查询 XML 字符串
     */
    default String buildDeviceStatusQueryXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>DeviceStatus</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    /**
     * 构建录像查询 XML
     *
     * @param sn        命令序列号
     * @param deviceIdentification  目标设备国标编号
     * @param channelIdentification 通道国标编号
     * @param startTime 开始时间（ISO 8601 格式，如 2026-03-30T00:00:00）
     * @param endTime   结束时间（ISO 8601 格式，如 2026-03-30T23:59:59）
     * @return 录像查询 XML 字符串
     */
    default String buildRecordInfoQueryXml(String sn, String deviceIdentification, String channelIdentification,
                                           String startTime, String endTime) {
        return buildRecordInfoQueryXml(sn, deviceIdentification, channelIdentification,
                startTime, endTime, 0, "all");
    }

    /** Explicit-SN cascade query; 2016 uses its standard {@code Type=all} fallback. */
    default String buildRecordInfoQueryXml(String sn, String deviceIdentification,
                                           String channelIdentification,
                                           String startTime, String endTime,
                                           int secrecy, String recordType) {
        validateRecordSecrecy(secrecy);
        normalizeRecordType(recordType);
        return """
                %s
                <Query>
                    <CmdType>RecordInfo</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <StartTime>%s</StartTime>
                    <EndTime>%s</EndTime>
                    <Secrecy>%d</Secrecy>
                    <Type>all</Type>
                </Query>
                """.formatted(xmlDeclaration(), escapeXmlText(sn),
                escapeXmlText(channelIdentification), escapeXmlText(startTime),
                escapeXmlText(endTime), secrecy);
    }

    /**
     * 构建按类型过滤的录像查询 XML（GB2022 增强）。
     * GB2016 忽略 recordType 参数，回退到标准录像查询。
     *
     * @param sn         命令序列号
     * @param deviceIdentification   目标设备国标编号
     * @param channelIdentification  通道国标编号
     * @param startTime  开始时间（ISO 8601 格式）
     * @param endTime    结束时间（ISO 8601 格式）
     * @param recordType 录像类型过滤（time=定时/alarm=报警/manual=手动/all=全部）
     * @return 带类型过滤的录像查询 XML 字符串
     */
    default String buildRecordInfoQueryXml(String sn, String deviceIdentification, String channelIdentification,
                                           String startTime, String endTime, String recordType) {
        return buildRecordInfoQueryXml(sn, deviceIdentification, channelIdentification,
                startTime, endTime, 0, recordType);
    }

    /** Builds one durable RecordInfo outbox packet for the superior platform. */
    default String buildRecordInfoResponseXml(RecordInfo response) {
        if (response == null || response.getSumNum() == null || response.getSumNum() < 0) {
            throw new IllegalArgumentException("RecordInfo response/SumNum is invalid");
        }
        requireXmlText(response.getSn(), "RecordInfo SN");
        requireXmlText(response.getDeviceIdentification(), "RecordInfo DeviceID");
        List<RecordInfo.RecordItem> items = response.getRecordList() == null
                ? List.of() : response.getRecordList().stream()
                .filter(java.util.Objects::nonNull).toList();
        if (response.getSumNum() < items.size()) {
            throw new IllegalArgumentException("RecordInfo SumNum is smaller than packet Num");
        }
        StringBuilder xml = new StringBuilder(512 + items.size() * 512);
        xml.append(xmlDeclaration()).append("\r\n<Response>\r\n")
                .append("<CmdType>RecordInfo</CmdType>\r\n");
        appendStrictXmlElement(xml, "SN", response.getSn());
        appendStrictXmlElement(xml, "DeviceID", response.getDeviceIdentification());
        appendStrictXmlElement(xml, "SumNum", response.getSumNum());
        xml.append("<RecordList Num=\"").append(items.size()).append("\">\r\n");
        for (RecordInfo.RecordItem item : items) {
            requireXmlText(item.getDeviceIdentification(), "RecordInfo item DeviceID");
            xml.append("<Item>\r\n");
            appendStrictXmlElement(xml, "DeviceID", item.getDeviceIdentification());
            appendStrictXmlElement(xml, "Name", item.getName());
            appendStrictXmlElement(xml, "FilePath", item.getFilePath());
            appendStrictXmlElement(xml, "Address", item.getAddress());
            appendStrictXmlElement(xml, "StartTime", item.getStartTime());
            appendStrictXmlElement(xml, "EndTime", item.getEndTime());
            appendStrictXmlElement(xml, "Secrecy", item.getSecrecy() == null ? 0 : item.getSecrecy());
            appendStrictXmlElement(xml, "Type", item.getType());
            appendOptionalStrictXmlElement(xml, "RecorderID", item.getRecorderId());
            if (item.getFileSize() != null) appendStrictXmlElement(xml, "FileSize", item.getFileSize());
            xml.append("</Item>\r\n");
        }
        return xml.append("</RecordList>\r\n</Response>\r\n").toString();
    }

    /**
     * 构建配置下载查询 XML
     *
     * @param sn         命令序列号
     * @param deviceIdentification   目标设备国标编号
     * @param configType 配置类型（BasicParam/VideoParamOpt/SVACEncodeConfig/SVACDecodeConfig）
     * @return 配置下载查询 XML 字符串
     */
    default String buildConfigDownloadXml(String sn, String deviceIdentification, String configType) {
        return """
                %s
                <Query>
                    <CmdType>ConfigDownload</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <ConfigType>%s</ConfigType>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification, configType);
    }

    // ======================== 控制类 XML 构建 ========================

    /**
     * 构建布防/撤防控制 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @param guardCmd 布防命令（SetGuard 或 ResetGuard）
     * @return 布防控制 XML 字符串
     */
    default String buildGuardControlXml(String sn, String deviceIdentification, String guardCmd) {
        return buildDeviceControlXml(
                sn, deviceIdentification, DeviceControlTypeEnum.GUARD, guardCmd);
    }

    /**
     * 构建设备远程重启控制 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 重启控制 XML 字符串
     */
    default String buildTeleBootXml(String sn, String deviceIdentification) {
        return buildDeviceControlXml(
                sn, deviceIdentification, DeviceControlTypeEnum.TELE_BOOT, "Boot");
    }

    /**
     * 构建强制关键帧控制 XML。
     *
     * <p>取值固定是 {@code Send}：GB/T 28181 要求
     * {@code <IFameCmd>Send</IFameCmd>}，而不是自闭合的 {@code <IFameCmd/>}。
     * 这条命令必须用专用构造：若走 controlValue 为 null 的通用分支，
     * 发出去就是空标签——部分设备把它当非法字段忽略后回非 OK，
     * 平台再把非 OK 判成控制失败，表现是「强制关键帧总是失败」。</p>
     *
     * @param sn                   命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 强制关键帧控制 XML 字符串
     */
    default String buildIFrameXml(String sn, String deviceIdentification) {
        return buildDeviceControlXml(
                sn, deviceIdentification, DeviceControlTypeEnum.I_FRAME, "Send");
    }

    /**
     * 构建录像控制 XML（GB2022 新增）。
     * 用于控制设备开始/停止录像。
     *
     * @param sn        命令序列号
     * @param deviceIdentification  目标设备国标编号
     * @param recordCmd 录像命令（Record 或 StopRecord）
     * @return 录像控制 XML 字符串
     */
    default String buildRecordControlXml(String sn, String deviceIdentification, String recordCmd) {
        return buildDeviceControlXml(
                sn, deviceIdentification, DeviceControlTypeEnum.RECORD, recordCmd);
    }

    /**
     * 构建已知枚举类型的通用设备控制 XML。
     *
     * <p>标签只能来自 {@link DeviceControlTypeEnum}，避免调用方把任意字符串拼成 XML 标签；
     * SN、设备编号和控制值统一做 XML 文本转义。协议版本的 XML 声明与实际消息字符集仍由
     * 当前 adapter 的 {@link #xmlDeclaration()} / {@link #getEncoding()} 决定。</p>
     *
     * @param sn 命令序列号
     * @param deviceIdentification 目标设备或通道国标编号
     * @param controlType 已知设备控制类型
     * @param controlValue 控制值；为空时保留历史自闭合标签行为
     * @return 设备控制 XML
     */
    default String buildDeviceControlXml(String sn, String deviceIdentification,
                                         DeviceControlTypeEnum controlType, String controlValue) {
        if (controlType == null) {
            throw new IllegalArgumentException("设备控制类型不能为空");
        }
        String tagName = controlType.getValue();
        String controlElement = controlValue == null || controlValue.isBlank()
                ? "<" + tagName + "/>"
                : "<" + tagName + ">" + escapeXmlText(controlValue) + "</" + tagName + ">";
        return """
                %s
                <Control>
                    <CmdType>DeviceControl</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    %s
                </Control>
                """.formatted(
                xmlDeclaration(), escapeXmlText(sn), escapeXmlText(deviceIdentification), controlElement);
    }

    /** XML 1.0 text-node escaping; element names never pass through this method. */
    default String escapeXmlText(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private String strictEscapeXmlText(String value) {
        StringBuilder safe = new StringBuilder(value.length());
        CharsetEncoder encoder = Charset.forName(getEncoding()).newEncoder();
        value.codePoints().forEach(codePoint -> {
            String character = new String(Character.toChars(codePoint));
            if (!isXml10Character(codePoint) || !encoder.canEncode(character)) {
                throw new IllegalArgumentException(
                        "RecordInfo text contains an invalid or unencodable character");
            }
            safe.append(character);
        });
        return safe.toString().replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static boolean isXml10Character(int codePoint) {
        return codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD
                || codePoint >= 0x20 && codePoint <= 0xD7FF
                || codePoint >= 0xE000 && codePoint <= 0xFFFD
                || codePoint >= 0x10000 && codePoint <= 0x10FFFF;
    }

    static void validateRecordSecrecy(int secrecy) {
        if (secrecy != 0 && secrecy != 1) {
            throw new IllegalArgumentException("RecordInfo Secrecy must be 0 or 1");
        }
    }

    static String normalizeRecordType(String recordType) {
        String normalized = recordType == null || recordType.isBlank()
                ? "all" : recordType.trim().toLowerCase(java.util.Locale.ROOT);
        if (!Set.of("all", "time", "alarm", "manual").contains(normalized)) {
            throw new IllegalArgumentException("unsupported RecordInfo Type");
        }
        return normalized;
    }

    private static void requireXmlText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is blank");
        }
    }

    // ======================== 订阅类 XML 构建 ========================

    /**
     * 构建告警订阅 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 告警订阅 XML 字符串
     */
    default String buildAlarmSubscribeXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>Alarm</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <StartAlarmPriority>0</StartAlarmPriority>
                    <EndAlarmPriority>0</EndAlarmPriority>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    /**
     * 构建目录订阅 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 目录订阅 XML 字符串
     */
    default String buildCatalogSubscribeXml(String sn, String deviceIdentification) {
        return """
                %s
                <Query>
                    <CmdType>Catalog</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    /**
     * 构建移动位置订阅 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @param interval 位置上报间隔（秒）
     * @return 移动位置订阅 XML 字符串
     */
    default String buildMobilePositionSubscribeXml(String sn, String deviceIdentification, int interval) {
        return """
                %s
                <Query>
                    <CmdType>MobilePosition</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <Interval>%d</Interval>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification, interval);
    }

    /**
     * 构建录像状态订阅 XML（GB2022 新增）。
     * GB2016 不支持此功能，默认返回空。
     *
     * @param sn       命令序列号
     * @param deviceIdentification 目标设备国标编号
     * @return 录像状态订阅 XML 字符串，GB2016 返回空字符串
     */
    default String buildRecordStatusSubscribeXml(String sn, String deviceIdentification) {
        return "";
    }

    // ======================== 通知类 XML 构建 ========================

    /**
     * 构建目录变更通知 XML（用于级联推送）
     *
     * @param sn       命令序列号
     * @param deviceIdentification 设备国标编号
     * @param event    变更事件类型（ON/OFF/VLOST/DEFECT/ADD/DEL/UPDATE）
     * @return 目录通知 XML 字符串
     */
    default String buildCatalogNotifyXml(String sn, String deviceIdentification, String event) {
        return """
                %s
                <Notify>
                    <CmdType>Catalog</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <SumNum>1</SumNum>
                    <DeviceList Num="1">
                        <Item>
                            <DeviceID>%s</DeviceID>
                            <Event>%s</Event>
                        </Item>
                    </DeviceList>
                </Notify>
                """.formatted(xmlDeclaration(), sn, deviceIdentification, deviceIdentification, event);
    }

    /**
     * 构建心跳通知 XML
     *
     * @param sn       命令序列号
     * @param deviceIdentification 设备国标编号
     * @return 心跳通知 XML 字符串
     */
    default String buildKeepaliveNotifyXml(String sn, String deviceIdentification) {
        return """
                %s
                <Notify>
                    <CmdType>Keepalive</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <Status>OK</Status>
                </Notify>
                """.formatted(xmlDeclaration(), sn, deviceIdentification);
    }

    // ======================== 告警类 XML 构建 ========================

    /**
     * 构建告警查询 XML（带告警级别过滤）
     *
     * @param sn                 命令序列号
     * @param deviceIdentification           目标设备国标编号
     * @param startAlarmPriority 起始告警级别（0=全部）
     * @param endAlarmPriority   结束告警级别（0=全部）
     * @return 告警查询 XML 字符串
     */
    default String buildAlarmQueryXml(String sn, String deviceIdentification,
                                      Integer startAlarmPriority, Integer endAlarmPriority) {
        return """
                %s
                <Query>
                    <CmdType>Alarm</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <StartAlarmPriority>%d</StartAlarmPriority>
                    <EndAlarmPriority>%d</EndAlarmPriority>
                </Query>
                """.formatted(xmlDeclaration(), sn, deviceIdentification,
                startAlarmPriority != null ? startAlarmPriority : 0,
                endAlarmPriority != null ? endAlarmPriority : 0);
    }

    /**
     * 构建告警确认 XML（GB2022 新增）。
     * 向设备发送告警确认消息，通知设备告警已被处理。
     *
     * @param sn         命令序列号
     * @param deviceIdentification   目标设备国标编号
     * @param alarmMethod 告警方式
     * @param alarmType   告警类型
     * @return 告警确认 XML 字符串
     */
    default String buildAlarmAckXml(String sn, String deviceIdentification,
                                    String alarmMethod, String alarmType) {
        return """
                %s
                <Control>
                    <CmdType>DeviceControl</CmdType>
                    <SN>%s</SN>
                    <DeviceID>%s</DeviceID>
                    <AlarmCmd>ResetAlarm</AlarmCmd>
                    <Info>
                        <AlarmMethod>%s</AlarmMethod>
                        <AlarmType>%s</AlarmType>
                    </Info>
                </Control>
                """.formatted(xmlDeclaration(), sn, deviceIdentification, alarmMethod, alarmType);
    }
}
