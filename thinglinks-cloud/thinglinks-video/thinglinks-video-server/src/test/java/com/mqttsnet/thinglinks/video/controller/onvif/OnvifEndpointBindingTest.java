package com.mqttsnet.thinglinks.video.controller.onvif;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <p>
 * ONVIF 端点的参数绑定方式。
 * 这几个端点不能用 {@code @RequestParam} 收参：前端的 defHttp 在非 GET 请求下会把
 * params 当成请求体发出去——两边对不上，UI 上的扫描与导入会一直 400，且后端没有任何报错线索。
 * 顺带钉住凭据不得走 query：ONVIF 账号密码进了 URL 就会落到访问日志里。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@DisplayName("ONVIF 端点参数绑定")
class OnvifEndpointBindingTest {

    /** 一旦出现在 query 里就会被访问日志记下的参数名。 */
    private static final Set<String> CREDENTIAL_NAMES = Set.of("username", "password", "authsecret", "secret");

    private List<Method> postMappings() {
        return Arrays.stream(OnvifController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PostMapping.class))
                .toList();
    }

    @Test
    @DisplayName("端点确实存在，别让筛选条件写错把断言变成空转")
    void shouldFindPostEndpoints() {
        assertThat(postMappings()).hasSize(3);
    }

    @Test
    @DisplayName("POST 端点一律从请求体取参，不用 @RequestParam")
    void shouldBindFromRequestBody() {
        for (Method method : postMappings()) {
            assertThat(method.getParameters())
                    .describedAs("%s 的参数", method.getName())
                    .allSatisfy(parameter -> {
                        assertThat(parameter.isAnnotationPresent(RequestParam.class))
                                .describedAs("%s 不应使用 @RequestParam", method.getName())
                                .isFalse();
                        assertThat(parameter.isAnnotationPresent(RequestBody.class))
                                .describedAs("%s 应使用 @RequestBody", method.getName())
                                .isTrue();
                    });
        }
    }

    @Test
    @DisplayName("凭据字段不出现在 query 参数里")
    void shouldNotCarryCredentialsInQuery() {
        for (Method method : postMappings()) {
            for (Parameter parameter : method.getParameters()) {
                RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
                if (requestParam == null) {
                    continue;
                }
                String name = requestParam.value().isBlank() ? parameter.getName() : requestParam.value();
                assertThat(CREDENTIAL_NAMES).doesNotContain(name.toLowerCase(Locale.ROOT));
            }
        }
    }
}
