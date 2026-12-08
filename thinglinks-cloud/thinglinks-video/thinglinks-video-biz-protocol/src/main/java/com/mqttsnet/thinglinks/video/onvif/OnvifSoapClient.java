package com.mqttsnet.thinglinks.video.onvif;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.onvif.OnvifProfile;
import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Locale;

/**
 * 极简 ONVIF SOAP 客户端。
 *
 * <p>不引入 CXF / JAX-WS，直接手写 SOAP envelope，原因：
 * <ul>
 *   <li>ONVIF 实际只用 5-6 个核心方法（GetDeviceInformation / GetCapabilities / GetProfiles / GetStreamUri / 几个 PTZ）</li>
 *   <li>WSDL/SOAP 工具链生成的代码量是手写版的 50 倍以上，几乎都是没用的 stub</li>
 *   <li>WS-Security 的 UsernameToken 在自动生成代码里反而要打额外补丁，手写更直接</li>
 * </ul>
 *
 * <p>使用：注入此 Bean，按方法名调用即可，所有方法都是无状态线程安全的。
 *
 * @author mqttsnet
 * @since 2026-04-25
 */
@Slf4j
@Component
public class OnvifSoapClient {

    /** Device 服务 SOAP 命名空间。 */
    private static final String NS_DEVICE = "http://www.onvif.org/ver10/device/wsdl";
    /** Media 服务 SOAP 命名空间（ver10 兼容大多数设备；ver20 部分新设备需要）。 */
    private static final String NS_MEDIA = "http://www.onvif.org/ver10/media/wsdl";
    /** 公共 schema 命名空间，用于 GetStreamUri 的 StreamSetup. */
    private static final String NS_TT = "http://www.onvif.org/ver10/schema";
    private static final String NS_PTZ = "http://www.onvif.org/ver20/ptz/wsdl";
    private static final String NS_EVENT = "http://www.onvif.org/ver10/events/wsdl";
    private static final String NS_SEARCH = "http://www.onvif.org/ver10/search/wsdl";
    private static final String NS_REPLAY = "http://www.onvif.org/ver10/replay/wsdl";
    private static final String NS_WSA = "http://www.w3.org/2005/08/addressing";
    private static final String NS_SOAP12_ENVELOPE = "http://www.w3.org/2003/05/soap-envelope";
    private static final String NS_SOAP11_ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/";

    /**
     * 显式直连，不吃 JVM 级代理（{@code http.proxyHost}）。
     *
     * <p>ONVIF 请求的对端永远是设备本身，经过正向代理没有意义，反而有害：
     * 代理连不上设备时回的 502/504 会被当成设备应答；而 {@code http.nonProxyHosts}
     * 只认通配符（{@code 10.*}），不认 CIDR（{@code 10.0.0.0/8}），照系统代理例外列表抄过来的配置
     * 挡不住局域网地址，这种错配在开发机和装了出网代理的服务器上都很常见。
     */
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    /**
     * 调用 {@code GetDeviceInformation}，返回 manufacturer / model / firmware / serialNumber 等。
     * <p>失败返回空 Map（不抛异常），避免设备发现流程因单台设备超时被打断。
     */
    public Map<String, String> getDeviceInformation(String xaddr, String username, String password) {
        String body = "<tds:GetDeviceInformation xmlns:tds=\"" + NS_DEVICE + "\"/>";
        try {
            Document doc = invoke(xaddr, body, username, password);
            Map<String, String> info = new LinkedHashMap<>();
            putText(doc, "Manufacturer", v -> info.put("manufacturer", v));
            putText(doc, "Model", v -> info.put("model", v));
            putText(doc, "FirmwareVersion", v -> info.put("firmware", v));
            putText(doc, "SerialNumber", v -> info.put("serialNumber", v));
            putText(doc, "HardwareId", v -> info.put("hardwareId", v));
            return info;
        } catch (Exception e) {
            log.warn("[ONVIF] GetDeviceInformation 失败: xaddr={}, error={}", xaddr, e.getMessage());
            return Map.of();
        }
    }

    /**
     * 列出设备所有 Media Profile（主码流 / 子码流 / ...）。
     */
    public List<OnvifProfile> getProfiles(String xaddr, String username, String password) {
        String body = "<trt:GetProfiles xmlns:trt=\"" + NS_MEDIA + "\"/>";
        Document doc;
        try {
            doc = invoke(xaddr, body, username, password);
        } catch (Exception e) {
            log.warn("[ONVIF] GetProfiles 失败: xaddr={}, error={}", xaddr, e.getMessage());
            return List.of();
        }
        List<OnvifProfile> profiles = new ArrayList<>();
        NodeList profileNodes = doc.getElementsByTagNameNS("*", "Profiles");
        for (int i = 0; i < profileNodes.getLength(); i++) {
            Element p = (Element) profileNodes.item(i);
            OnvifProfile.OnvifProfileBuilder b = OnvifProfile.builder()
                    .token(p.getAttribute("token"))
                    .name(textOf(p, "Name"));
            // VideoEncoderConfiguration → Encoding / Resolution / RateControl
            Element venc = firstChild(p, "VideoEncoderConfiguration");
            if (venc != null) {
                b.videoEncoding(textOf(venc, "Encoding"));
                Element resolution = firstChild(venc, "Resolution");
                if (resolution != null) {
                    parseInt(textOf(resolution, "Width"), b::width);
                    parseInt(textOf(resolution, "Height"), b::height);
                }
                Element rate = firstChild(venc, "RateControl");
                if (rate != null) {
                    parseInt(textOf(rate, "FrameRateLimit"), b::frameRate);
                    parseInt(textOf(rate, "BitrateLimit"), b::bitrate);
                }
            }
            profiles.add(b.build());
        }
        return profiles;
    }

    /**
     * 取指定 Profile 的 RTSP 拉流 URL。{@code StreamSetup.Stream=RTP-Unicast, Transport.Protocol=RTSP}。
     */
    public Optional<String> getStreamUri(String xaddr, String username, String password, String profileToken) {
        String body = "<trt:GetStreamUri xmlns:trt=\"" + NS_MEDIA + "\">"
                + "<trt:StreamSetup>"
                + "<tt:Stream xmlns:tt=\"" + NS_TT + "\">RTP-Unicast</tt:Stream>"
                + "<tt:Transport xmlns:tt=\"" + NS_TT + "\"><tt:Protocol>RTSP</tt:Protocol></tt:Transport>"
                + "</trt:StreamSetup>"
                + "<trt:ProfileToken>" + escapeXml(profileToken) + "</trt:ProfileToken>"
                + "</trt:GetStreamUri>";
        try {
            Document doc = invoke(xaddr, body, username, password);
            // 成功响应里只有一个 Uri 节点
            NodeList uri = doc.getElementsByTagNameNS("*", "Uri");
            if (uri.getLength() == 0) {
                return Optional.empty();
            }
            return Optional.ofNullable(uri.item(0).getTextContent()).map(String::trim).filter(s -> !s.isEmpty());
        } catch (Exception e) {
            log.warn("[ONVIF] GetStreamUri 失败: xaddr={}, profileToken={}, error={}",
                    xaddr, profileToken, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 查询设备能力集，取出各子服务的服务地址。
     * PTZ 操作必须发到设备自报的 PTZ XAddr，不能想当然拼 device_service 路径。
     *
     * @param xaddr    设备服务地址
     * @param username ONVIF 用户名
     * @param password ONVIF 密码
     * @return 服务名（media/ptz/events/imaging/search/replay）到服务地址的映射，取不到时为空 Map
     */
    /**
     * 设置设备时间，用 UTC 下发。
     *
     * <p>为什么用 UTC 而不是本地时间：{@code SetSystemDateAndTime} 的 {@code UTCDateTime}
     * 字段按定义就是 UTC，而设备的时区由它自己的 {@code TimeZone} 设置决定。
     * 下发本地时间会让设备再叠一次时区偏移，偏差正好是一个时区。</p>
     *
     * <p>{@code DateTimeType} 固定 {@code Manual}：走 {@code NTP} 的话设备会去问它自己配的
     * NTP 服务器，平台这次下发的时间根本不生效——表现是「校时接口返回成功但时间没变」。</p>
     *
     * @param deviceXaddr 设备服务地址
     * @param username    用户名
     * @param password    口令
     * @param utc         要设置的 UTC 时间
     */
    public void setSystemDateAndTime(String deviceXaddr, String username, String password,
                                     java.time.ZonedDateTime utc) {
        java.time.ZonedDateTime t = utc.withZoneSameInstant(java.time.ZoneOffset.UTC);
        String body = "<tds:SetSystemDateAndTime xmlns:tds=\"" + NS_DEVICE + "\">"
                + "<tds:DateTimeType>Manual</tds:DateTimeType>"
                + "<tds:DaylightSavings>false</tds:DaylightSavings>"
                + "<tds:UTCDateTime>"
                + "<tt:Time xmlns:tt=\"" + NS_TT + "\">"
                + "<tt:Hour>" + t.getHour() + "</tt:Hour>"
                + "<tt:Minute>" + t.getMinute() + "</tt:Minute>"
                + "<tt:Second>" + t.getSecond() + "</tt:Second>"
                + "</tt:Time>"
                + "<tt:Date xmlns:tt=\"" + NS_TT + "\">"
                + "<tt:Year>" + t.getYear() + "</tt:Year>"
                + "<tt:Month>" + t.getMonthValue() + "</tt:Month>"
                + "<tt:Day>" + t.getDayOfMonth() + "</tt:Day>"
                + "</tt:Date>"
                + "</tds:UTCDateTime>"
                + "</tds:SetSystemDateAndTime>";
        execute(deviceXaddr, body, username, password, "SetSystemDateAndTime");
    }

    public Map<String, String> getServiceAddresses(String xaddr, String username, String password) {
        String body = "<tds:GetCapabilities xmlns:tds=\"" + NS_DEVICE + "\">"
                + "<tds:Category>All</tds:Category>"
                + "</tds:GetCapabilities>";
        try {
            Document doc = invoke(xaddr, body, username, password);
            Map<String, String> addresses = new LinkedHashMap<>();
            putServiceAddress(doc, "Media", "media", addresses);
            putServiceAddress(doc, "PTZ", "ptz", addresses);
            putServiceAddress(doc, "Events", "events", addresses);
            putServiceAddress(doc, "Imaging", "imaging", addresses);
            putServiceAddress(doc, "Search", "search", addresses);
            putServiceAddress(doc, "Replay", "replay", addresses);
            return addresses;
        } catch (Exception e) {
            log.warn("[ONVIF] GetCapabilities 失败: xaddr={}, error={}", xaddr, e.getMessage());
            return Map.of();
        }
    }

    /**
     * 连续移动（云台方向与变倍共用）。速度为 ONVIF 归一化取值，范围 [-1, 1]。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     * @param panSpeed     水平速度
     * @param tiltSpeed    垂直速度
     * @param zoomSpeed    变倍速度
     */
    public void continuousMove(String ptzXaddr, String username, String password, String profileToken,
                               double panSpeed, double tiltSpeed, double zoomSpeed) {
        String body = "<tptz:ContinuousMove xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:Velocity>"
                + "<tt:PanTilt xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(panSpeed)
                + "\" y=\"" + formatSpeed(tiltSpeed) + "\"/>"
                + "<tt:Zoom xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(zoomSpeed) + "\"/>"
                + "</tptz:Velocity>"
                + "</tptz:ContinuousMove>";
        execute(ptzXaddr, body, username, password, "ContinuousMove");
    }

    /**
     * 停止云台移动与变倍。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     */
    /**
     * 绝对定位：把云台转到指定坐标。
     *
     * <p>与 {@link #continuousMove} 的量纲完全不同：这里的 pan/tilt/zoom 是
     * <b>归一化坐标</b>（ONVIF 的 PTZ 空间，通常 pan/tilt ∈ [-1,1]、zoom ∈ [0,1]），
     * 而连续移动那三个参数是<b>速度</b>。混用会让「转到最左」变成「以最大速度向左转」。</p>
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     用户名
     * @param password     口令
     * @param profileToken 媒体 profile
     * @param pan          水平坐标
     * @param tilt         垂直坐标
     * @param zoom         变倍坐标
     * @param speed        转动速度，null 表示交给设备用默认速度
     */
    /**
     * 定位类命令的可选 Speed 片段。
     *
     * <p>ONVIF 允许省略 Speed，让设备用自己的默认速度。给了就三个轴用同一个值——
     * 平台层没有分轴速度的概念，硬拆成三个入参只会多三个没人填的字段。</p>
     *
     * @param speed 速度，null 表示不带 Speed
     * @return XML 片段，speed 为 null 时是空串
     */
    private String moveSpeedElement(Double speed) {
        if (speed == null) {
            return "";
        }
        return "<tptz:Speed>"
                + "<tt:PanTilt xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(speed)
                + "\" y=\"" + formatSpeed(speed) + "\"/>"
                + "<tt:Zoom xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(speed) + "\"/>"
                + "</tptz:Speed>";
    }

    public void absoluteMove(String ptzXaddr, String username, String password, String profileToken,
                             double pan, double tilt, double zoom, Double speed) {
        String velocity = moveSpeedElement(speed);
        String body = "<tptz:AbsoluteMove xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:Position>"
                + "<tt:PanTilt xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(pan)
                + "\" y=\"" + formatSpeed(tilt) + "\"/>"
                + "<tt:Zoom xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(zoom) + "\"/>"
                + "</tptz:Position>"
                + velocity
                + "</tptz:AbsoluteMove>";
        execute(ptzXaddr, body, username, password, "AbsoluteMove");
    }

    /**
     * 相对定位：在当前位置上做增量移动。
     *
     * <p>参数是<b>位移量</b>而不是坐标，也不是速度。设备侧会把结果裁剪到自身量程内。</p>
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     用户名
     * @param password     口令
     * @param profileToken 媒体 profile
     * @param pan          水平位移
     * @param tilt         垂直位移
     * @param zoom         变倍位移
     * @param speed        转动速度，null 表示交给设备用默认速度
     */
    public void relativeMove(String ptzXaddr, String username, String password, String profileToken,
                             double pan, double tilt, double zoom, Double speed) {
        String velocity = moveSpeedElement(speed);
        String body = "<tptz:RelativeMove xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:Translation>"
                + "<tt:PanTilt xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(pan)
                + "\" y=\"" + formatSpeed(tilt) + "\"/>"
                + "<tt:Zoom xmlns:tt=\"" + NS_TT + "\" x=\"" + formatSpeed(zoom) + "\"/>"
                + "</tptz:Translation>"
                + velocity
                + "</tptz:RelativeMove>";
        execute(ptzXaddr, body, username, password, "RelativeMove");
    }

    public void stop(String ptzXaddr, String username, String password, String profileToken) {
        String body = "<tptz:Stop xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:PanTilt>true</tptz:PanTilt>"
                + "<tptz:Zoom>true</tptz:Zoom>"
                + "</tptz:Stop>";
        execute(ptzXaddr, body, username, password, "Stop");
    }

    /**
     * 调用预置位。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     * @param presetToken  预置位 Token
     */
    public void gotoPreset(String ptzXaddr, String username, String password,
                           String profileToken, String presetToken) {
        String body = "<tptz:GotoPreset xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:PresetToken>" + escapeXml(presetToken) + "</tptz:PresetToken>"
                + "</tptz:GotoPreset>";
        execute(ptzXaddr, body, username, password, "GotoPreset");
    }

    /**
     * 设置预置位到当前位置。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     * @param presetToken  预置位 Token
     */
    public void setPreset(String ptzXaddr, String username, String password,
                          String profileToken, String presetToken) {
        String body = "<tptz:SetPreset xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:PresetToken>" + escapeXml(presetToken) + "</tptz:PresetToken>"
                + "</tptz:SetPreset>";
        execute(ptzXaddr, body, username, password, "SetPreset");
    }

    /**
     * 删除预置位。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     * @param presetToken  预置位 Token
     */
    public void removePreset(String ptzXaddr, String username, String password,
                             String profileToken, String presetToken) {
        String body = "<tptz:RemovePreset xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "<tptz:PresetToken>" + escapeXml(presetToken) + "</tptz:PresetToken>"
                + "</tptz:RemovePreset>";
        execute(ptzXaddr, body, username, password, "RemovePreset");
    }

    /**
     * 列出设备上已有的预置位。
     * <p>ONVIF 的预置位身份是设备自己给的不透明 token，不保证是数字，也不保证连续；
     * 名字则由设备保存，所以这里能读到真名，不像国标只能靠平台侧记。
     * <p>查询失败按"读不到"处理返回空列表，与 {@link #getProfiles} 一致：
     * 一台相机不支持 GetPresets 不该让整个页面报错。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     * @return 设备上的预置位，读不到时返回空列表
     */
    public List<OnvifPreset> getPresets(String ptzXaddr, String username, String password,
                                        String profileToken) {
        String body = "<tptz:GetPresets xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "</tptz:GetPresets>";
        Document doc;
        try {
            doc = invoke(ptzXaddr, body, username, password);
        } catch (Exception e) {
            log.warn("[ONVIF] GetPresets 失败: xaddr={}, error={}", ptzXaddr, e.getMessage());
            return List.of();
        }
        List<OnvifPreset> presets = new ArrayList<>();
        NodeList presetNodes = doc.getElementsByTagNameNS("*", "Preset");
        for (int i = 0; i < presetNodes.getLength(); i++) {
            Element preset = (Element) presetNodes.item(i);
            String token = preset.getAttribute("token");
            if (token == null || token.isBlank()) {
                // token 是调用预置位的唯一凭据，没有它这一条就是不可用的，列出来只会误导
                continue;
            }
            presets.add(new OnvifPreset(token, textOf(preset, "Name")));
        }
        return presets;
    }

    /**
     * 设备上的一个预置位。
     *
     * @param token 预置位 Token
     * @param name  预置位名称，设备未提供时为 {@code null}
     */
    public record OnvifPreset(String token, String name) {
    }

    /**
     * 检索设备上的录像时段（Profile G）。
     * <p>先 {@code FindRecordings} 拿到检索令牌，再轮询 {@code GetRecordingSearchResults} 取结果——
     * 设备侧检索是异步的，令牌拿到手不代表结果已经就绪。
     *
     * @param searchXaddr 检索服务地址
     * @param username    ONVIF 用户名
     * @param password    ONVIF 密码
     * @param startTime   起始时间，ISO8601 UTC
     * @param endTime     结束时间，ISO8601 UTC
     * @param maxResults  最多返回条数
     * @return 录像时段，按设备返回顺序
     */
    public List<OnvifRecording> findRecordings(String searchXaddr, String username, String password,
                                               String startTime, String endTime, int maxResults) {
        String findBody = "<tse:FindRecordings xmlns:tse=\"" + NS_SEARCH + "\">"
                + "<tse:Scope>"
                + "<tt:IncludedSources xmlns:tt=\"" + NS_TT + "\"/>"
                + "</tse:Scope>"
                + "<tse:MaxMatches>" + maxResults + "</tse:MaxMatches>"
                + "<tse:KeepAliveTime>PT60S</tse:KeepAliveTime>"
                + "</tse:FindRecordings>";
        Document findDoc = executeForDocument(searchXaddr, findBody, username, password, "FindRecordings");
        NodeList tokenNodes = findDoc.getElementsByTagNameNS("*", "SearchToken");
        if (tokenNodes.getLength() == 0 || tokenNodes.item(0).getTextContent() == null) {
            throw BizException.wrap("ONVIF 检索未返回 SearchToken: " + searchXaddr);
        }
        String searchToken = tokenNodes.item(0).getTextContent().trim();

        String resultBody = "<tse:GetRecordingSearchResults xmlns:tse=\"" + NS_SEARCH + "\">"
                + "<tse:SearchToken>" + escapeXml(searchToken) + "</tse:SearchToken>"
                + "<tse:MinResults>1</tse:MinResults>"
                + "<tse:MaxResults>" + maxResults + "</tse:MaxResults>"
                + "<tse:WaitTime>PT5S</tse:WaitTime>"
                + "</tse:GetRecordingSearchResults>";
        Document resultDoc = executeForDocument(searchXaddr, resultBody, username, password,
                "GetRecordingSearchResults");

        List<OnvifRecording> recordings = new ArrayList<>();
        NodeList informations = resultDoc.getElementsByTagNameNS("*", "RecordingInformation");
        for (int i = 0; i < informations.getLength(); i++) {
            Element info = (Element) informations.item(i);
            String token = childText(info, "RecordingToken");
            String from = childText(info, "EarliestRecording");
            String until = childText(info, "LatestRecording");
            String content = childText(info, "Content");
            // 时间缺一端就无法定位到具体片段，收下也没法用，跳过并交由调用方按数量判断
            if (token == null || from == null || until == null) {
                log.warn("[ONVIF] 录像条目缺少令牌或时间，已跳过: token={}, from={}, until={}", token, from, until);
                continue;
            }
            recordings.add(new OnvifRecording(token, from, until, content));
        }
        return recordings;
    }

    /**
     * 取某段录像的回放地址（Profile G）。
     * <p>时间选择落在这个 URI 与后续 RTSP 会话上，不需要往 {@code addStreamProxy} 里塞 Range 头——
     * 这正是设备侧回放能走通的原因。
     *
     * @param replayXaddr    回放服务地址
     * @param username       ONVIF 用户名
     * @param password       ONVIF 密码
     * @param recordingToken 录像令牌，来自 {@link #findRecordings}
     * @return RTSP 回放地址
     */
    public String getReplayUri(String replayXaddr, String username, String password, String recordingToken) {
        String body = "<trp:GetReplayUri xmlns:trp=\"" + NS_REPLAY + "\">"
                + "<trp:StreamSetup>"
                + "<tt:Stream xmlns:tt=\"" + NS_TT + "\">RTP-Unicast</tt:Stream>"
                + "<tt:Transport xmlns:tt=\"" + NS_TT + "\"><tt:Protocol>RTSP</tt:Protocol></tt:Transport>"
                + "</trp:StreamSetup>"
                + "<trp:RecordingToken>" + escapeXml(recordingToken) + "</trp:RecordingToken>"
                + "</trp:GetReplayUri>";
        Document doc = executeForDocument(replayXaddr, body, username, password, "GetReplayUri");
        NodeList uris = doc.getElementsByTagNameNS("*", "Uri");
        if (uris.getLength() == 0 || uris.item(0).getTextContent() == null
                || uris.item(0).getTextContent().isBlank()) {
            throw BizException.wrap("ONVIF 回放未返回地址: recordingToken=" + recordingToken);
        }
        return uris.item(0).getTextContent().trim();
    }

    /**
     * 取直接子元素的文本，取不到返回 null。
     *
     * @param parent    父元素
     * @param localName 子元素名
     * @return 文本内容
     */
    private String childText(Element parent, String localName) {
        NodeList nodes = parent.getElementsByTagNameNS("*", localName);
        if (nodes.getLength() == 0) {
            return null;
        }
        String text = nodes.item(0).getTextContent();
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    /**
     * 设备上的一段录像。
     *
     * @param recordingToken 录像令牌，取回放地址时要用
     * @param earliest       该段最早时间，ISO8601
     * @param latest         该段最晚时间，ISO8601
     * @param content        设备给出的描述，可能为空
     */
    public record OnvifRecording(String recordingToken, String earliest, String latest, String content) {
    }

    /**
     * 创建拉取点订阅，之后用返回的地址轮询事件。
     *
     * @param eventXaddr        事件服务地址
     * @param username          ONVIF 用户名
     * @param password          ONVIF 密码
     * @param initialTerminationSeconds 订阅初始有效期（秒）
     * @return 订阅端点地址
     */
    public String createPullPointSubscription(String eventXaddr, String username, String password,
                                              int initialTerminationSeconds) {
        String body = "<tev:CreatePullPointSubscription xmlns:tev=\"" + NS_EVENT + "\">"
                + "<tev:InitialTerminationTime>PT" + initialTerminationSeconds + "S</tev:InitialTerminationTime>"
                + "</tev:CreatePullPointSubscription>";
        Document doc = executeForDocument(eventXaddr, body, username, password, "CreatePullPointSubscription");
        // SubscriptionReference/Address 是后续 PullMessages 的目标，取不到就等于订阅没成功
        NodeList refs = doc.getElementsByTagNameNS("*", "SubscriptionReference");
        if (refs.getLength() > 0) {
            Element address = firstChild((Element) refs.item(0), "Address");
            if (address != null && address.getTextContent() != null && !address.getTextContent().isBlank()) {
                return address.getTextContent().trim();
            }
        }
        throw BizException.wrap("ONVIF 订阅未返回 SubscriptionReference 地址: " + eventXaddr);
    }

    /**
     * 拉取订阅到的事件。
     *
     * @param subscriptionUrl 订阅端点地址
     * @param username        ONVIF 用户名
     * @param password        ONVIF 密码
     * @param timeoutSeconds  设备侧等待新事件的时长（秒）
     * @param messageLimit    单次最多返回条数
     * @return 事件列表，按设备返回顺序
     */
    public List<OnvifEvent> pullMessages(String subscriptionUrl, String username, String password,
                                         int timeoutSeconds, int messageLimit) {
        String body = "<tev:PullMessages xmlns:tev=\"" + NS_EVENT + "\">"
                + "<tev:Timeout>PT" + timeoutSeconds + "S</tev:Timeout>"
                + "<tev:MessageLimit>" + messageLimit + "</tev:MessageLimit>"
                + "</tev:PullMessages>";
        Document doc = executeForDocument(subscriptionUrl, body, username, password, "PullMessages");
        List<OnvifEvent> events = new ArrayList<>();
        NodeList messages = doc.getElementsByTagNameNS("*", "NotificationMessage");
        for (int i = 0; i < messages.getLength(); i++) {
            Element message = (Element) messages.item(i);
            String topic = "";
            Element topicNode = firstChild(message, "Topic");
            if (topicNode != null && topicNode.getTextContent() != null) {
                topic = topicNode.getTextContent().trim();
            }
            Map<String, String> items = new LinkedHashMap<>();
            NodeList simpleItems = message.getElementsByTagNameNS("*", "SimpleItem");
            for (int j = 0; j < simpleItems.getLength(); j++) {
                Element item = (Element) simpleItems.item(j);
                String name = item.getAttribute("Name");
                if (name != null && !name.isBlank()) {
                    items.put(name, item.getAttribute("Value"));
                }
            }
            String utcTime = "";
            NodeList times = message.getElementsByTagNameNS("*", "Message");
            if (times.getLength() > 0) {
                utcTime = ((Element) times.item(0)).getAttribute("UtcTime");
            }
            events.add(new OnvifEvent(topic, utcTime, items));
        }
        return events;
    }

    /**
     * 退订。
     *
     * @param subscriptionUrl 订阅端点地址
     * @param username        ONVIF 用户名
     * @param password        ONVIF 密码
     */
    public void unsubscribe(String subscriptionUrl, String username, String password) {
        String body = "<wsnt:Unsubscribe xmlns:wsnt=\"http://docs.oasis-open.org/wsn/b-2\"/>";
        execute(subscriptionUrl, body, username, password, "Unsubscribe");
    }

    /**
     * 一条 ONVIF 事件。
     *
     * @param topic   事件主题，如 tns1:RuleEngine/CellMotionDetector/Motion
     * @param utcTime 设备给出的事件时间，ISO8601
     * @param items   事件携带的键值对
     */
    public record OnvifEvent(String topic, String utcTime, Map<String, String> items) {
    }

    /**
     * 重启设备。
     *
     * @param xaddr    设备服务地址
     * @param username ONVIF 用户名
     * @param password ONVIF 密码
     * @return 设备返回的重启提示信息，没有则为空串
     */
    public String systemReboot(String xaddr, String username, String password) {
        String body = "<tds:SystemReboot xmlns:tds=\"" + NS_DEVICE + "\"/>";
        Document doc = executeForDocument(xaddr, body, username, password, "SystemReboot");
        NodeList message = doc.getElementsByTagNameNS("*", "Message");
        if (message.getLength() == 0 || message.item(0).getTextContent() == null) {
            return "";
        }
        return message.item(0).getTextContent().trim();
    }

    /**
     * 请求同步点，强制设备立即产生一个关键帧。
     *
     * @param mediaXaddr   媒体服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     */
    public void setSynchronizationPoint(String mediaXaddr, String username, String password, String profileToken) {
        String body = "<trt:SetSynchronizationPoint xmlns:trt=\"" + NS_MEDIA + "\">"
                + "<trt:ProfileToken>" + escapeXml(profileToken) + "</trt:ProfileToken>"
                + "</trt:SetSynchronizationPoint>";
        execute(mediaXaddr, body, username, password, "SetSynchronizationPoint");
    }

    /**
     * 转到看守位。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     */
    public void gotoHomePosition(String ptzXaddr, String username, String password, String profileToken) {
        String body = "<tptz:GotoHomePosition xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "</tptz:GotoHomePosition>";
        execute(ptzXaddr, body, username, password, "GotoHomePosition");
    }

    /**
     * 把当前位置设为看守位。
     *
     * @param ptzXaddr     PTZ 服务地址
     * @param username     ONVIF 用户名
     * @param password     ONVIF 密码
     * @param profileToken 媒体 Profile Token
     */
    public void setHomePosition(String ptzXaddr, String username, String password, String profileToken) {
        String body = "<tptz:SetHomePosition xmlns:tptz=\"" + NS_PTZ + "\">"
                + "<tptz:ProfileToken>" + escapeXml(profileToken) + "</tptz:ProfileToken>"
                + "</tptz:SetHomePosition>";
        execute(ptzXaddr, body, username, password, "SetHomePosition");
    }

    /**
     * 执行一次需要读取返回内容的调用，失败时抛出而不是吞掉。
     *
     * @param xaddr     服务地址
     * @param body      SOAP Body
     * @param username  ONVIF 用户名
     * @param password  ONVIF 密码
     * @param operation 操作名，用于日志与异常文案
     * @return 响应文档
     */
    private Document executeForDocument(String xaddr, String body, String username,
                                        String password, String operation) {
        if (xaddr == null || xaddr.isBlank()) {
            throw BizException.wrap("ONVIF 设备未记录服务地址，无法执行 " + operation);
        }
        try {
            Document doc = invoke(xaddr, body, username, password);
            log.info("[ONVIF] {} 成功: xaddr={}", operation, xaddr);
            return doc;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.wrap("ONVIF " + operation + " 失败: " + e.getMessage());
        }
    }

    /**
     * 执行一次没有返回值的 PTZ 调用。
     * 与查询类方法不同，这里失败必须抛出：吞掉异常会让调用方以为云台已经转了。
     *
     * @param xaddr     服务地址
     * @param body      SOAP Body
     * @param username  ONVIF 用户名
     * @param password  ONVIF 密码
     * @param operation 操作名，用于日志与异常文案
     */
    private void execute(String xaddr, String body, String username, String password, String operation) {
        if (xaddr == null || xaddr.isBlank()) {
            throw BizException.wrap("ONVIF 设备未记录 PTZ 服务地址，无法执行 " + operation);
        }
        try {
            invoke(xaddr, body, username, password);
            log.info("[ONVIF] {} 成功: xaddr={}", operation, xaddr);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.wrap("ONVIF " + operation + " 失败: " + e.getMessage());
        }
    }

    /**
     * 存活探测：这个地址后面还有没有一台 ONVIF 设备。
     *
     * <p>用 {@code GetSystemDateAndTime} 是有讲究的——ONVIF 核心规范把它列为无需认证即可调用的命令，
     * 所以它只回答「设备在不在」，不掺杂口令对不对、权限够不够。改过密码、权限被降级的设备照样答得上来。
     *
     * <p>判据是「对端是不是在用 ONVIF 的语言说话」，而不是「有没有字节回来」：
     * <ul>
     *   <li>响应体是 SOAP Envelope（含任意状态码下的 SOAP Fault）—— 在线</li>
     *   <li>HTTP 401 —— 在线：设备在做 HTTP Digest 认证，改过凭据的设备必须算活的，否则整片误杀</li>
     *   <li>其余一切 —— 不可达：连接失败、超时，以及非 SOAP 的应答。
     *       设备与平台之间常隔着代理、端口映射、内网穿透、反向代理，这些中间层在设备不在时
     *       照样会回 502/504、404 页面甚至 200 的 HTML，那是中间层在说话，不是设备</li>
     * </ul>
     * 连续失败到阈值才会真的判离线，偶发的非标准应答不会造成状态抖动。
     *
     * @param xaddr 设备 Device 服务地址
     * @return 探测结论
     */
    public LivenessProbeResult probe(String xaddr) {
        if (xaddr == null || xaddr.isBlank()) {
            return LivenessProbeResult.SKIPPED;
        }
        String envelope = buildEnvelope("<tds:GetSystemDateAndTime xmlns:tds=\"" + NS_DEVICE + "\"/>", null, null);
        HttpResponse<String> response;
        try {
            response = send(xaddr, envelope);
        } catch (InterruptedException interrupted) {
            // 关停信号，不是设备的问题：恢复中断标志，本轮不作判断
            Thread.currentThread().interrupt();
            return LivenessProbeResult.SKIPPED;
        } catch (IllegalArgumentException malformed) {
            // 地址本身不合法，这是档案配置问题，不是设备不在了
            log.debug("[ONVIF] 存活探测地址无法解析，跳过: xaddr={}", xaddr);
            return LivenessProbeResult.SKIPPED;
        } catch (IOException unreachable) {
            // 连接超时、连接被拒、DNS 解析失败、读超时——没有任何字节从设备回来
            log.debug("[ONVIF] 存活探测不可达: xaddr={}, error={}", xaddr, unreachable.getMessage());
            return LivenessProbeResult.UNREACHABLE;
        }
        if (response.statusCode() == 401 || isSoapEnvelope(response.body())) {
            return LivenessProbeResult.ALIVE;
        }
        log.debug("[ONVIF] 存活探测收到的不是设备应答，判为不可达: xaddr={}, status={}",
                xaddr, response.statusCode());
        return LivenessProbeResult.UNREACHABLE;
    }

    // ============== SOAP 调用通用流程 ==============

    /**
     * 向 ONVIF 设备发起 SOAP 调用并解析响应。
     * <p>UserName/Password 留空（null/blank）时不附加 WS-Security Header，便于免认证设备。
     *
     * @param xaddr      设备 SOAP 端点
     * @param soapAction SOAP body 内的请求元素 XML（不包含 envelope）
     * @return 解析后的响应 Document
     */
    private Document invoke(String xaddr, String soapAction, String username, String password) throws Exception {
        HttpResponse<String> response = send(xaddr, buildEnvelope(soapAction, username, password));
        if (response.statusCode() >= 400) {
            // 把 SOAP Fault 解析出来给上层
            String reason = parseSoapFaultReason(response.body()).orElse(response.body());
            throw BizException.wrap("ONVIF 请求失败 status=" + response.statusCode() + ": " + reason);
        }
        return parseXml(response.body());
    }

    private HttpResponse<String> send(String xaddr, String envelope) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(xaddr))
                .header("Content-Type", "application/soap+xml; charset=utf-8")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(envelope, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /**
     * 响应体是否为 SOAP Envelope（1.2 与 1.1 都认，老设备仍有回 1.1 的）。
     */
    private boolean isSoapEnvelope(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            Element root = parseXml(body).getDocumentElement();
            return root != null
                    && "Envelope".equals(root.getLocalName())
                    && (NS_SOAP12_ENVELOPE.equals(root.getNamespaceURI())
                    || NS_SOAP11_ENVELOPE.equals(root.getNamespaceURI()));
        } catch (Exception notXml) {
            return false;
        }
    }

    private String buildEnvelope(String soapAction, String username, String password) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .append("<s:Envelope xmlns:s=\"").append(NS_SOAP12_ENVELOPE).append("\">");
        sb.append("<s:Header>");
        if (username != null && !username.isBlank() && password != null) {
            sb.append(OnvifAuthenticator.buildSecurityHeader(username, password));
        }
        sb.append("</s:Header>");
        sb.append("<s:Body>").append(soapAction).append("</s:Body>");
        sb.append("</s:Envelope>");
        return sb.toString();
    }

    private Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        // XXE 防御：禁用外部实体解析
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setExpandEntityReferences(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private Optional<String> parseSoapFaultReason(String body) {
        try {
            Document doc = parseXml(body);
            NodeList reason = doc.getElementsByTagNameNS("*", "Text");
            if (reason.getLength() > 0) {
                return Optional.ofNullable(reason.item(0).getTextContent());
            }
        } catch (Exception ignored) {
            // body 不是合法 XML，原样返回
        }
        return Optional.empty();
    }

    // ============== DOM 辅助 ==============

    private void putText(Document doc, String localName, java.util.function.Consumer<String> setter) {
        NodeList nodes = doc.getElementsByTagNameNS("*", localName);
        if (nodes.getLength() > 0) {
            String text = nodes.item(0).getTextContent();
            if (text != null && !text.isBlank()) {
                setter.accept(text.trim());
            }
        }
    }

    private String textOf(Element parent, String localName) {
        Element child = firstChild(parent, localName);
        return child == null ? null : child.getTextContent();
    }

    private Element firstChild(Element parent, String localName) {
        NodeList children = parent.getChildNodes();
        AtomicReference<Element> ref = new AtomicReference<>();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && localName.equals(n.getLocalName())) {
                ref.set((Element) n);
                break;
            }
        }
        return ref.get();
    }

    private void parseInt(String value, java.util.function.Consumer<Integer> setter) {
        if (value == null || value.isBlank()) {
            return;
        }
        try {
            setter.accept(Integer.parseInt(value.trim()));
        } catch (NumberFormatException ignored) {
            // 设备返回非数字（如某些山寨设备会写浮点），忽略
        }
    }

    /**
     * 从能力集响应里取出某个子服务的地址。
     *
     * @param doc       能力集响应
     * @param localName 能力集里的服务节点名
     * @param key       写入映射时使用的键
     * @param target    结果映射
     */
    private void putServiceAddress(Document doc, String localName, String key, Map<String, String> target) {
        NodeList nodes = doc.getElementsByTagNameNS("*", localName);
        if (nodes.getLength() == 0) {
            return;
        }
        Element xaddr = firstChild((Element) nodes.item(0), "XAddr");
        if (xaddr != null && xaddr.getTextContent() != null && !xaddr.getTextContent().isBlank()) {
            target.put(key, xaddr.getTextContent().trim());
        }
    }

    /**
     * 按 ONVIF 要求格式化归一化速度，并夹到 [-1, 1]。
     * 必须固定用 Locale.ROOT：某些区域会把小数点渲染成逗号，设备直接拒收。
     *
     * @param speed 速度
     * @return 格式化后的速度
     */
    private static String formatSpeed(double speed) {
        double clamped = Math.max(-1.0D, Math.min(1.0D, speed));
        return String.format(Locale.ROOT, "%.2f", clamped);
    }

    private static String escapeXml(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
