package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccountResultVO;
import com.mqttsnet.thinglinks.system.facade.DefUserFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 账号信息查询。取数走 {@link DefUserFacade#findSelf}，底层为 {@code /inner/defUser/self}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountTool {

    private final DefUserFacade defUserFacade;

    /**
     * 查询当前凭证持有人的账号信息。
     *
     * <p>账号是跨租户唯一的，与凭证绑定的租户无关。
     */
    public MyAccountResultVO currentAccount() {
        Long userId = ContextUtil.getUserId();
        ArgumentAssert.notNull(userId, "无法获取当前用户");

        R<DefUserMcpResultVO> result = defUserFacade.findSelf(userId);
        // 上游不可用与"查不到"必须区分，否则模型会当作账号不存在
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("账号信息服务");
        }
        DefUserMcpResultVO user = result.getData();
        ArgumentAssert.notNull(user, "未找到当前账号信息");

        LocalDateTime passwordExpireTime = user.getPasswordExpireTime();
        return MyAccountResultVO.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickName(user.getNickName())
                .email(user.getEmail())
                .mobile(user.getMobile())
                .sex(user.getSex())
                .enabled(user.getState())
                .lastLoginTime(user.getLastLoginTime())
                .passwordErrorNum(user.getPasswordErrorNum())
                .passwordErrorLastTime(user.getPasswordErrorLastTime())
                .passwordExpireTime(passwordExpireTime)
                .passwordExpired(passwordExpireTime != null && passwordExpireTime.isBefore(LocalDateTime.now()))
                .build();
    }
}
