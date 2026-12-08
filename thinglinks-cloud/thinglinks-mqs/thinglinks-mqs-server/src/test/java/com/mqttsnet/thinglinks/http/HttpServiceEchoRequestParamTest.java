package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.oauth.api.DictApi;
import com.mqttsnet.thinglinks.oauth.api.OrgApi;
import com.mqttsnet.thinglinks.oauth.api.PositionApi;
import com.mqttsnet.thinglinks.system.api.DefUserApi;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpServiceEchoRequestParamTest {

    @Test
    void serializesSerializableEchoIdsAtTheHttpBoundary() {
        Set<Serializable> ids = new LinkedHashSet<>();
        ids.add(1L);
        ids.add("role-A");

        RestClient.Builder userBuilder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer userServer = MockRestServiceServer.bindTo(userBuilder).build();
        DefUserApi userApi = createClient(userBuilder, DefUserApi.class);
        com.mqttsnet.thinglinks.system.facade.impl.DefUserFacadeImpl userFacade =
                new com.mqttsnet.thinglinks.system.facade.impl.DefUserFacadeImpl();
        ReflectionTestUtils.setField(userFacade, "defUserApi", userApi);
        expectEchoRequest(userServer, "/echo/user/findByIds");
        userFacade.findByIds(ids);
        userServer.verify();

        RestClient.Builder dictBuilder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer dictServer = MockRestServiceServer.bindTo(dictBuilder).build();
        DictApi dictApi = createClient(dictBuilder, DictApi.class);
        com.mqttsnet.thinglinks.oauth.facade.impl.DictFacadeImpl dictFacade =
                new com.mqttsnet.thinglinks.oauth.facade.impl.DictFacadeImpl();
        ReflectionTestUtils.setField(dictFacade, "dictApi", dictApi);
        expectEchoRequest(dictServer, "/echo/dict/findByIds");
        dictFacade.findByIds(ids);
        dictServer.verify();

        RestClient.Builder orgBuilder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer orgServer = MockRestServiceServer.bindTo(orgBuilder).build();
        OrgApi orgApi = createClient(orgBuilder, OrgApi.class);
        com.mqttsnet.thinglinks.oauth.facade.impl.OrgFacadeImpl orgFacade =
                new com.mqttsnet.thinglinks.oauth.facade.impl.OrgFacadeImpl();
        ReflectionTestUtils.setField(orgFacade, "orgApi", orgApi);
        expectEchoRequest(orgServer, "/echo/org/findByIds");
        orgFacade.findByIds(ids);
        orgServer.verify();

        RestClient.Builder positionBuilder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer positionServer = MockRestServiceServer.bindTo(positionBuilder).build();
        PositionApi positionApi = createClient(positionBuilder, PositionApi.class);
        com.mqttsnet.thinglinks.oauth.facade.impl.PositionFacadeImpl positionFacade =
                new com.mqttsnet.thinglinks.oauth.facade.impl.PositionFacadeImpl();
        ReflectionTestUtils.setField(positionFacade, "positionApi", positionApi);
        expectEchoRequest(positionServer, "/echo/position/findByIds");
        positionFacade.findByIds(ids);
        positionServer.verify();
    }

    private static void expectEchoRequest(MockRestServiceServer server, String path) {
        server.expect(requestTo("http://localhost" + path + "?ids=1&ids=role-A"))
                .andExpect(method(POST))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
    }

    private static <T> T createClient(RestClient.Builder builder, Class<T> clientType) {
        return HttpServiceProxyFactory
                .builderFor(RestClientAdapter.create(builder.build()))
                .build()
                .createClient(clientType);
    }
}
