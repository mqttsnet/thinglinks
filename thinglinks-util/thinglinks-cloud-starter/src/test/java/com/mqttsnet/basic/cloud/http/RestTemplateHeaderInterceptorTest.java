package com.mqttsnet.basic.cloud.http;

import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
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

class RestTemplateHeaderInterceptorTest {

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
        ContextUtil.remove();
    }

    @Test
    void asynchronousCallCopiesContextWithoutUrlEncoding() throws Exception {
        ContextUtil.set("custom-header", "custom value");
        HttpHeaders headers = intercept(new HttpHeaders());

        assertThat(headers.getFirst("custom-header")).isEqualTo("custom value");
    }

    @Test
    void servletCallOnlyEnrichesHeadersAlreadyPresentOnRequest() throws Exception {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        servletRequest.addHeader(ContextConstants.TENANT_ID_HEADER, "200");
        servletRequest.addHeader(ContextConstants.TRACE_ID_HEADER, "incoming-trace");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));

        HttpHeaders headers = new HttpHeaders();
        headers.set(ContextConstants.TENANT_ID_HEADER, "placeholder");
        intercept(headers);

        assertThat(headers.get(ContextConstants.TENANT_ID_HEADER)).containsExactly("placeholder", "200");
        assertThat(headers.containsHeader(ContextConstants.TRACE_ID_HEADER)).isFalse();
    }

    private HttpHeaders intercept(HttpHeaders headers) throws Exception {
        HttpRequest request = new TestHttpRequest(headers);
        ClientHttpRequestExecution execution = (ignoredRequest, ignoredBody) -> mock();
        new RestTemplateHeaderInterceptor().intercept(request, new byte[0], execution);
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
