package com.mqttsnet.thinglinks.base.controller.user;

import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.base.biz.user.BaseEmployeeBiz;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TenantApprovalRequestTest {
    @Test
    void bothClientsSubmitAnApplicationAndTheServerChoosesItsOwner() throws Exception {
        var access = mock(OperationsAccess.class);
        var employees = mock(BaseEmployeeBiz.class);
        var controller = new BaseEmployeeController(mock(EchoService.class), employees, access);
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        String url = "/baseEmployee/toExamineTenantAndBindUser";
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"tenantId":"41","reviewComments":"approved"}
                        """)).andExpect(status().isOk());
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"tenantId":42,"reviewComments":"legacy","isBind":true,"userIdList":[817]}
                        """)).andExpect(status().isOk());
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        var order = inOrder(access, employees);
        order.verify(access).require("tenant:tenant:tenant:toExamine");
        order.verify(employees).toExamineTenantAndBindUser(41L, "approved");
        order.verify(access).require("tenant:tenant:tenant:toExamine");
        order.verify(employees).toExamineTenantAndBindUser(42L, "legacy");
        order.verifyNoMoreInteractions();
    }
}
