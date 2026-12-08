package com.mqttsnet.thinglinks.video.media.zlm;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaRestClient;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.RetryableMediaRestClient;
import com.mqttsnet.thinglinks.video.utils.MediaUrlUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;

/**
 * Description:
 * ZLMediaKit REST 客户端实现。
 * 封装对 ZLMediaKit 最新版本 HTTP API 的调用，
 * 所有请求自动携带 secret 鉴权参数。
 * 内置重试机制，支持配置化的重试次数和退避策略。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class ZlmRestClient implements MediaRestClient {

    private final RestTemplate restTemplate;
    private final RetryableMediaRestClient retryClient;

    public ZlmRestClient(MediaRestConfig config) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(config.getConnectTimeout());
        factory.setReadTimeout(config.getReadTimeout());
        this.restTemplate = new RestTemplate(factory);
        // 内部代理：将自身的核心请求逻辑包装为可重试
        this.retryClient = new RetryableMediaRestClient(
                new InternalClient(), config.getRetryMaxAttempts(),
                config.getRetryInitialInterval(), config.getRetryMultiplier());
        log.info("ZlmRestClient初始化完成: connectTimeout={}ms, readTimeout={}ms, 重试={}次",
                config.getConnectTimeout(), config.getReadTimeout(), config.getRetryMaxAttempts());
    }

    @Override
    public MediaApiResult get(VideoMediaServer mediaServer, String api, Map<String, Object> params) {
        log.debug("[ZLM] GET请求: server={}, port={}, api={}",
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
        return retryClient.get(mediaServer, api, params);
    }

    @Override
    public MediaApiResult post(VideoMediaServer mediaServer, String api, JSONObject body) {
        log.debug("[ZLM] POST请求: server={}, port={}, api={}",
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
        return retryClient.post(mediaServer, api, body);
    }

    /** Executes one POST attempt and preserves whether a remote JSON response was actually parsed. */
    public MediaNodeService.OneShotRtpStartResult postOneShot(VideoMediaServer mediaServer,
                                                              String api,
                                                              JSONObject body) {
        log.debug("[ZLM] one-shot POST请求: server={}, port={}, api={}",
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
        MediaApiResult response = new InternalClient().post(mediaServer, api, body);
        return hasExplicitLegalNumericCode(response)
                ? MediaNodeService.OneShotRtpStartResult.parsed(response)
                : MediaNodeService.OneShotRtpStartResult.unknown();
    }

    private boolean hasExplicitLegalNumericCode(MediaApiResult response) {
        if (response == null || response.getRawBody() == null) return false;
        try {
            Object code = JSON.parseObject(response.getRawBody()).get("code");
            if (!(code instanceof Number number)) return false;
            BigDecimal numericCode = new BigDecimal(number.toString()).stripTrailingZeros();
            return numericCode.scale() <= 0
                    && numericCode.compareTo(BigDecimal.valueOf(Integer.MIN_VALUE)) >= 0
                    && numericCode.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0;
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    @Override
    public MediaApiResult postForm(VideoMediaServer mediaServer, String api, Map<String, Object> params) {
        log.debug("[ZLM] POST_FORM请求: server={}, port={}, api={}",
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
        return retryClient.postForm(mediaServer, api, params);
    }

    @Override
    public String buildUrl(VideoMediaServer mediaServer, String api) {
        return MediaUrlUtils.buildApiUrl(mediaServer.getHost(), mediaServer.getHttpPort(), "index/api/" + api);
    }

    /**
     * 构建带 secret 的 URL Builder
     */
    private UriComponentsBuilder buildUrlWithSecret(VideoMediaServer mediaServer, String api) {
        var url = buildUrl(mediaServer, api);
        var builder = UriComponentsBuilder.fromUriString(url);
        if (StrUtil.isNotBlank(mediaServer.getSecret())) {
            builder.queryParam("secret", mediaServer.getSecret());
        }
        return builder;
    }

    /**
     * 执行 HTTP GET 请求并解析响应
     */
    /**
     * 取回一个返回二进制而不是 JSON 的接口。
     *
     * <p>ZLM 的 {@code getSnap} 直接回 JPEG 字节。走 {@link #get} 那条路会先被读成 String、
     * 再交给 JSON 解析，对图片字节必然失败——落到「ZLM响应JSON解析失败」，
     * 调用方看到的是一个恒定的失败，而不是「拿不到图」的真实原因。</p>
     *
     * @param mediaServer 目标节点
     * @param api         接口名
     * @param params      查询参数
     * @return 响应字节；请求失败或响应为空时返回空
     */
    public Optional<byte[]> getBinary(VideoMediaServer mediaServer, String api, Map<String, Object> params) {
        var url = buildUrlWithSecret(mediaServer, api);
        if (params != null) {
            params.forEach((key, value) -> url.queryParam(key, Objects.toString(value, "")));
        }
        // 与 executeGet 同口径：只记接口与目标，绝不记 query——里面带着 secret。
        log.info("[ZLM] GET(binary) {} -> {}:{}", safeLogValue(api),
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort());
        try {
            byte[] body = restTemplate.getForObject(url.build().encode().toUri(), byte[].class);
            if (body == null || body.length == 0) {
                log.warn("[ZLM] 二进制响应为空: server={}, api={}",
                        safeLogValue(mediaServer.getHost()), safeLogValue(api));
                return Optional.empty();
            }
            return Optional.of(body);
        } catch (Exception failure) {
            log.warn("[ZLM] 二进制接口调用失败: server={}, api={}, error={}",
                    safeLogValue(mediaServer.getHost()), safeLogValue(api),
                    safeFailureMessage(failure));
            return Optional.empty();
        }
    }

    private MediaApiResult executeGet(String url, VideoMediaServer mediaServer, String api) {
        // 只记接口与目标，绝不记 query：里面带着 secret，脱敏也不写，避免日后改动把凭据漏出去。
        log.info("[ZLM] GET {} -> {}:{}", safeLogValue(api),
                safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort());
        try {
            log.debug("[ZLM] 发送GET请求: server={}, port={}, api={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
            var responseStr = restTemplate.getForObject(url, String.class);
            return parseResponse(api, responseStr, mediaServer);
        } catch (ResourceAccessException e) {
            String safeError = safeFailureMessage(e);
            log.error("[ZLM] 服务器连接失败: server={}, port={}, api={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api), safeError);
            return MediaApiResult.timeout("ZLM服务器连接超时: " + safeError);
        } catch (Exception e) {
            String safeError = safeFailureMessage(e);
            log.error("[ZLM] API调用异常: server={}, port={}, api={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api), safeError);
            return MediaApiResult.fail(-2, "ZLM API调用异常: " + safeError);
        }
    }

    /**
     * 执行 HTTP POST 请求并解析响应
     */
    private MediaApiResult executePost(java.net.URI url, VideoMediaServer mediaServer, String api) {
        try {
            log.debug("[ZLM] 发送POST请求: server={}, port={}, api={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api));
            var responseStr = restTemplate.postForObject(url, null, String.class);
            return parseResponse(api, responseStr, mediaServer);
        } catch (ResourceAccessException e) {
            String safeError = safeFailureMessage(e);
            log.error("[ZLM] 服务器连接失败: server={}, port={}, api={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api), safeError);
            return MediaApiResult.timeout("ZLM服务器连接超时: " + safeError);
        } catch (Exception e) {
            String safeError = safeFailureMessage(e);
            log.error("[ZLM] API调用异常: server={}, port={}, api={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api), safeError);
            return MediaApiResult.fail(-2, "ZLM API调用异常: " + safeError);
        }
    }

    /**
     * 解析响应内容
     */
    private MediaApiResult parseResponse(String api, String responseStr, VideoMediaServer mediaServer) {
        int responseLength = responseStr == null ? 0 : responseStr.length();
        if (StrUtil.isBlank(responseStr)) {
            log.warn("[ZLM] 响应为空: server={}, port={}, api={}, responseLength={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api), responseLength);
            return MediaApiResult.fail(-2, "ZLM响应为空");
        }
        JSONObject json;
        try {
            json = JSON.parseObject(responseStr);
        } catch (Exception parseFailure) {
            String safeError = safeFailureType(parseFailure);
            log.warn("[ZLM] 响应JSON解析失败: server={}, port={}, api={}, responseLength={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api),
                    responseLength, safeError);
            return MediaApiResult.fail(-2, "ZLM响应JSON解析失败: " + safeError);
        }
        if (json == null) {
            log.warn("[ZLM] 响应JSON解析失败: server={}, port={}, api={}, responseLength={}, error={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api),
                    responseLength, safeLogValue("parsed response is null"));
            return MediaApiResult.fail(-2, "ZLM响应JSON解析失败");
        }
        int code = json.getIntValue("code");
        String safeResponseMessage = safeRemoteMessage(json.getString("msg"));
        var result = MediaApiResult.builder()
                .code(code)
                .msg(code == 0 ? "success" : safeResponseMessage)
                .data(json)
                .rawBody(responseStr)
                .build();
        if (code != 0) {
            log.warn("[ZLM] API返回错误: server={}, port={}, api={}, responseLength={}, code={}, msg={}",
                    safeLogValue(mediaServer.getHost()), mediaServer.getHttpPort(), safeLogValue(api),
                    responseLength, code, safeResponseMessage);
        }
        return result;
    }

    private String safeRemoteMessage(String message) {
        String safeMessage = safeLogValue(message);
        return StrUtil.isBlank(safeMessage) ? "ZLM API返回错误" : safeMessage;
    }

    private String safeFailureMessage(Throwable failure) {
        Throwable mostSpecific = failure;
        while (mostSpecific.getCause() != null && mostSpecific.getCause() != mostSpecific) {
            mostSpecific = mostSpecific.getCause();
        }
        String message = mostSpecific == failure ? failure.getClass().getSimpleName() : mostSpecific.getMessage();
        if (StrUtil.isBlank(message)) {
            message = mostSpecific.getClass().getSimpleName();
        }
        return safeLogValue(message);
    }

    private String safeFailureType(Throwable failure) {
        return safeLogValue(failure.getClass().getSimpleName());
    }

    private String safeLogValue(String value) {
        return SensitiveLogSanitizer.sanitize(value);
    }

    /**
     * 内部客户端：不带重试的核心请求逻辑，供 RetryableMediaRestClient 包装
     */
    private class InternalClient implements MediaRestClient {
        @Override
        public MediaApiResult get(VideoMediaServer mediaServer, String api, Map<String, Object> params) {
            var url = buildUrlWithSecret(mediaServer, api);
            if (params != null) {
                params.forEach((key, value) -> url.queryParam(key, Objects.toString(value, "")));
            }
            return executeGet(url.toUriString(), mediaServer, api);
        }

        @Override
        public MediaApiResult post(VideoMediaServer mediaServer, String api, JSONObject body) {
            var url = buildUrlWithSecret(mediaServer, api);
            if (body != null) {
                body.forEach((key, value) -> url.queryParam(key, Objects.toString(value, "")));
            }
            return executePost(encodedUri(url), mediaServer, api);
        }

        @Override
        public MediaApiResult postForm(VideoMediaServer mediaServer, String api, Map<String, Object> params) {
            var url = buildUrlWithSecret(mediaServer, api);
            if (params != null) {
                params.forEach((key, value) -> url.queryParam(key, Objects.toString(value, "")));
            }
            return executePost(encodedUri(url), mediaServer, api);
        }

        /**
         * 构建已编码的 URI，避免交给 RestTemplate 的 String 重载被二次编码。
         *
         * <p>ZLM 的 setServerConfig 参数里带的是完整回调地址（形如
         * {@code http://gw/hook/on_play?hookToken=xxx}）。把它拼进 query 后若以 String 形式
         * 传给 RestTemplate，会被当作 URI 模板再编码一次，值里的 {@code =} 变成 {@code %3D}，
         * ZLM 存下的回调地址就成了 {@code ?hookToken%3Dxxx}——参数名整个连在一起，
         * 平台侧永远取不到 hookToken，每个 Hook 都鉴权失败。
         */
        private java.net.URI encodedUri(UriComponentsBuilder builder) {
            return builder.build().encode().toUri();
        }

        @Override
        public String buildUrl(VideoMediaServer mediaServer, String api) {
            return ZlmRestClient.this.buildUrl(mediaServer, api);
        }
    }
}
