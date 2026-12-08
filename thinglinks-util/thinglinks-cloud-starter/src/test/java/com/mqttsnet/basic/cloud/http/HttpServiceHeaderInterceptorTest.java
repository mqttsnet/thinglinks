package com.mqttsnet.basic.cloud.http;

import cn.hutool.core.util.URLUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import io.seata.core.context.RootContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.URI;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class HttpServiceHeaderInterceptorTest {

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
        ContextUtil.remove();
        if (RootContext.inGlobalTransaction()) {
            RootContext.unbind();
        }
    }

    @Test
    void servletHeaderTakesPrecedenceAndContextValueIsEncoded() throws Exception {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        servletRequest.addHeader(ContextConstants.TENANT_ID_HEADER, "200");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));
        ContextUtil.setTenantId(100L);
        ContextUtil.setLogTraceId("trace value");

        HttpHeaders headers = intercept();

        assertThat(headers.getFirst(ContextConstants.TENANT_ID_HEADER)).isEqualTo("200");
        assertThat(headers.getFirst(ContextConstants.TRACE_ID_HEADER)).isEqualTo(URLUtil.encode("trace value"));
        assertThat(headers.get(ContextConstants.TRACE_ID_HEADER)).containsExactly(URLUtil.encode("trace value"));
        assertThat(headers.getFirst(ContextConstants.FEIGN)).isEqualTo("true");
    }

    @Test
    void asynchronousCallCopiesAllContextValuesWithoutBlankHeaders() throws Exception {
        ContextUtil.setTenantId(100L);
        ContextUtil.set("custom-header", "custom value");

        HttpHeaders headers = intercept();

        assertThat(headers.getFirst(ContextConstants.TENANT_ID_HEADER)).isEqualTo(URLUtil.encode("100"));
        assertThat(headers.getFirst("custom-header")).isEqualTo(URLUtil.encode("custom value"));
        assertThat(headers.headerSet()).allSatisfy(entry -> {
            assertThat(entry.getKey()).isNotBlank();
            assertThat(entry.getValue()).allSatisfy(value -> assertThat(value).isNotBlank());
        });
    }

    @Test
    void rootContextXidAndCompatibilityMarkerUseSingleAuthoritativeValues() throws Exception {
        RootContext.bind("xid-100");
        ContextUtil.set(RootContext.KEY_XID, "stale-xid");
        ContextUtil.set(ContextConstants.FEIGN, "false");

        HttpHeaders headers = intercept();

        assertThat(headers.get(RootContext.KEY_XID)).containsExactly("xid-100");
        assertThat(headers.get(ContextConstants.FEIGN)).containsExactly("true");
    }

    private HttpHeaders intercept() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        HttpRequest request = new TestHttpRequest(headers);
        ClientHttpRequestExecution execution = (ignoredRequest, ignoredBody) -> mock();
        new HttpServiceHeaderInterceptor().intercept(request, new byte[0], execution);
        return headers;
    }

    private record TestHttpRequest(HttpHeaders headers) implements HttpRequest {
        @Override
        public HttpMethod getMethod() {
            return HttpMethod.GET;
        }

        @Override
        public URI getURI() {
            return URI.create("http://thinglinks-base-server/inner/test");
        }

        @Override
        public HttpHeaders getHeaders() {
            return this.headers;
        }

        @Override
        public Map<String, Object> getAttributes() {
            return Map.of();
        }
    }
}
