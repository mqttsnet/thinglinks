package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyProfileResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeMcpResultVO;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class ProfileToolTest {

    private static final Long USER_ID = 1452186486253289472L;
    private static final Long EMPLOYEE_ID = 339843960220418056L;
    private static final Long TENANT_ID = 1L;

    private DefUserFacade userFacade;
    private BaseEmployeeFacade employeeFacade;
    private DefTenantFacade tenantFacade;
    private ProfileTool tool;

    @BeforeEach
    void setUp() {
        userFacade = mock(DefUserFacade.class);
        employeeFacade = mock(BaseEmployeeFacade.class);
        tenantFacade = mock(DefTenantFacade.class);
        tool = new ProfileTool(userFacade, employeeFacade, tenantFacade);
        ContextUtil.setUserId(USER_ID);
        ContextUtil.setEmployeeId(EMPLOYEE_ID);
        ContextUtil.setTenantId(TENANT_ID);

        when(userFacade.findSelf(anyLong())).thenReturn(R.success(
                DefUserMcpResultVO.builder().id(USER_ID).username("thinglinks").nickName("超管").build()));
        when(tenantFacade.findSelf(anyLong())).thenReturn(R.success(
                DefTenantMcpResultVO.builder().id(TENANT_ID).name("MqttsNet").build()));
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BaseEmployeeMcpResultVO employee() {
        return BaseEmployeeMcpResultVO.builder()
                .id(EMPLOYEE_ID)
                .realName("张三")
                .state(Boolean.TRUE)
                .positionName("研发工程师")
                .companyName("某某科技")
                .deptName("研发部")
                .orgNames(List.of("某某科技", "研发部"))
                .build();
    }

    @Test
    void 拼出跨两库的完整画像() {
        when(employeeFacade.findSelf(EMPLOYEE_ID)).thenReturn(R.success(employee()));

        MyProfileResultVO result = tool.currentProfile();

        assertEquals("thinglinks", result.getUsername());
        assertEquals("张三", result.getRealName());
        assertEquals("MqttsNet", result.getTenantName());
        assertEquals("研发工程师", result.getPositionName());
        assertEquals("研发部", result.getDeptName());
        assertFalse(result.getWithoutOrg());
    }

    /**
     * 未挂组织是常态（企业管理员通常如此），要如实返回并标记，不能报错
     */
    @Test
    void 未挂组织时标记withoutOrg而不报错() {
        when(employeeFacade.findSelf(anyLong())).thenReturn(R.success(
                BaseEmployeeMcpResultVO.builder().id(EMPLOYEE_ID).realName("张三").build()));

        MyProfileResultVO result = tool.currentProfile();

        assertTrue(result.getWithoutOrg());
        assertTrue(result.getOrgNames().isEmpty());
        assertNull(result.getCompanyName());
    }

    @Test
    void 组织清单为null时也视为未挂组织() {
        when(employeeFacade.findSelf(anyLong())).thenReturn(R.success(
                employee().setOrgNames(null)));

        assertTrue(tool.currentProfile().getWithoutOrg());
    }

    /**
     * 企业名称只是锦上添花，取不到不该让整个画像失败
     */
    @Test
    void 企业名称取不到时画像仍然可用() {
        when(employeeFacade.findSelf(anyLong())).thenReturn(R.success(employee()));
        when(tenantFacade.findSelf(anyLong())).thenReturn(R.timeout());

        MyProfileResultVO result = tool.currentProfile();

        assertNull(result.getTenantName());
        assertEquals("张三", result.getRealName());
    }

    /**
     * 账号与员工是画像的主体，它们降级必须显式报错而不是产出残缺画像
     */
    @Test
    void 账号服务降级时抛出可识别的错误() {
        when(userFacade.findSelf(anyLong())).thenReturn(R.timeout());

        RuntimeException e = assertThrows(RuntimeException.class, () -> tool.currentProfile());
        assertTrue(e.getMessage().contains("暂时不可用"), () -> e.getMessage());
    }

    @Test
    void 员工服务降级时抛出可识别的错误() {
        when(employeeFacade.findSelf(anyLong())).thenReturn(R.timeout());

        RuntimeException e = assertThrows(RuntimeException.class, () -> tool.currentProfile());
        assertTrue(e.getMessage().contains("暂时不可用"), () -> e.getMessage());
    }

    @Test
    void 身份缺失时不查上游() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentProfile());
        verify(userFacade, never()).findSelf(any());
        verify(employeeFacade, never()).findSelf(any());
    }
}
