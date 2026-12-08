package com.mqttsnet.thinglinks.oauth.controller;

import com.mqttsnet.thinglinks.oauth.granter.RefreshTokenGranter;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class RootControllerTest {
    @Test
    void acceptsNewJsonAndExistingQueryAndFormClients() throws Exception {
        var granter = mock(RefreshTokenGranter.class);
        var mvc = MockMvcBuilders.standaloneSetup(new RootController(null, granter, null, null)).build();
        String path = "/anyTenant/refresh";
        var query = post(path).param("refreshToken", "query");
        var noBody = post(path).contentType("application/json").param("refreshToken", "no-body");
        var emptyJson = post(path).contentType("application/json").content("{}").param("refreshToken", "empty-json");
        var form = post(path).contentType("application/x-www-form-urlencoded").formField("refreshToken", "form");
        var json = post(path).contentType("application/json").content("{\"refreshToken\":\"json\"}");

        for (var request : List.of(query, noBody, emptyJson, form, json)) {
            assertEquals(200, mvc.perform(request).andReturn().getResponse().getStatus());
        }
        for (String value : List.of("query", "no-body", "empty-json", "form", "json")) {
            verify(granter).refresh(value);
        }
    }
}
