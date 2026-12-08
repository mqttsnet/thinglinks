package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccountResultVO;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账号信息里唯一需要判断的字段是「密码过没过期」——其余都是直传。
 * 它按当前时刻算,边界搞错的话,用户会被告知一个和登录页不一致的结论。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class AccountToolTest {

    private static final long USER_ID = 1452186486253289472L;

    private DefUserFacade facade;
    private AccountTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DefUserFacade.class);
        tool = new AccountTool(facade);
        ContextUtil.setUserId(USER_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private void userWith(LocalDateTime passwordExpireTime) {
        when(facade.findSelf(anyLong())).thenReturn(R.success(DefUserMcpResultVO.builder()
                .id(USER_ID).username("admin").nickName("内置超管")
                .state(Boolean.TRUE)
                .passwordExpireTime(passwordExpireTime)
                .build()));
    }

    @Test
    void 过期时间在过去判为已过期() {
        userWith(LocalDateTime.now().minusDays(1));

        assertTrue(tool.currentAccount().getPasswordExpired());
    }

    @Test
    void 过期时间在未来判为未过期() {
        userWith(LocalDateTime.now().plusDays(30));

        assertFalse(tool.currentAccount().getPasswordExpired());
    }

    /** 没设过期时间是「永不过期」，不是「已过期」——判反了会让用户白跑一趟去改密码 */
    @Test
    void 没有过期时间判为未过期() {
        userWith(null);

        MyAccountResultVO result = tool.currentAccount();

        assertFalse(result.getPasswordExpired(), "空值被判成已过期，用户会被告知一个不存在的问题");
    }

    @Test
    void 基本字段原样带出() {
        userWith(null);

        MyAccountResultVO result = tool.currentAccount();

        assertEquals(USER_ID, result.getUserId());
        assertEquals("admin", result.getUsername());
        assertEquals("内置超管", result.getNickName());
    }

    @Test
    void 无用户上下文时本地拦下() {
        ContextUtil.remove();

        assertThrows(ArgumentException.class, () -> tool.currentAccount());
        verify(facade, never()).findSelf(anyLong());
    }

    /** 上游抖动与「账号不存在」必须分开，否则模型会说你的账号没了 */
    @Test
    void 下游超时报成可重试而不是账号不存在() {
        when(facade.findSelf(anyLong())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.currentAccount());

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
        assertFalse(e.getMessage().contains("未找到"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 下游正常但查不到账号时报未找到() {
        when(facade.findSelf(anyLong())).thenReturn(R.success(null));

        assertThrows(ArgumentException.class, () -> tool.currentAccount());
    }
}
