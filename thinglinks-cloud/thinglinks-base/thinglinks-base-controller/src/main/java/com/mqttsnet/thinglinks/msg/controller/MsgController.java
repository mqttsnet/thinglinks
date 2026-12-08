package com.mqttsnet.thinglinks.msg.controller;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.annotation.user.LoginUser;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.thinglinks.model.entity.system.SysUser;
import com.mqttsnet.thinglinks.msg.biz.MsgBiz;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgSendVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgPublishVO;
import com.mqttsnet.thinglinks.base.converter.ExtendNoticeMcpConverter;
import com.mqttsnet.thinglinks.msg.service.ExtendNoticeService;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * <p>
 * 前端控制器
 * 消息
 * </p>
 *
 * @author mqttsnet
 * @date 2022-07-10 11:41:17
 * @create [2022-07-10 11:41:17] [mqttsnet] [代码生成器生成]
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/inner")
@Tag(name = "inner-消息模版")
public class MsgController {
    private final MsgBiz msgBiz;
    private final ExtendNoticeService extendNoticeService;

    /** 站内信条数的缺省值与硬上限。与 boot-impl 的 MsgFacadeImpl 保持一致 */
    private static final int DEFAULT_NOTICE_LIMIT = 20;
    private static final int MAX_NOTICE_LIMIT = 100;


    @Operation(summary = "根据模板发送消息", description = "根据模板发送消息")
    @PostMapping("/extendMsg/sendByTemplate")
    @WebLog("发送消息")
    public R<Boolean> sendByTemplate(@RequestBody @Validated(SuperEntity.Update.class) ExtendMsgSendVO data, @Parameter(hidden = true) @LoginUser(isEmployee = true) SysUser sysUser) {
        return R.success(msgBiz.sendByTemplate(data, sysUser));
    }

    @Operation(summary = "发布站内信", description = "供内部服务发布站内信")
    @PostMapping("/extendMsg/publish")
    @WebLog("发布站内信")
    public R<Boolean> publish(@RequestBody ExtendMsgPublishVO data,
                              @Parameter(hidden = true) @LoginUser(isEmployee = true) SysUser sysUser) {
        return R.success(msgBiz.publish(data, sysUser));
    }

    /**
     * 内部接口-查某人的站内信与公告
     *
     * <p><b>只读</b>。本类另外两个方法是发送与发布，那两条不对只读调用方开放。
     *
     * <p>{@code recipientId} 不可省——省了就会把别人的站内信一起读回来，
     * 这个约束在 Service 层也有一道 {@code ArgumentAssert}。
     *
     * @param recipientId 收件人（员工id）
     * @param isRead      是否已读，可空表示不限
     * @param isHandle    是否已处理，可空表示不限
     * @param limit       返回条数上限，可空
     * @return 通知清单，多取一条用于判断是否被截断
     */
    @Operation(summary = "查站内信与公告", description = "按收件人查，只读")
    @GetMapping("/extendMsg/listNotices")
    public R<List<ExtendNoticeMcpResultVO>> listNoticesByNorthbound(
            @RequestParam("recipientId") Long recipientId,
            @RequestParam(value = "isRead", required = false) Boolean isRead,
            @RequestParam(value = "isHandle", required = false) Boolean isHandle,
            @RequestParam(value = "limit", required = false) Integer limit) {
        log.info("listNoticesByNorthbound recipientId:{}, isRead:{}, isHandle:{}, limit:{}",
                recipientId, isRead, isHandle, limit);
        int safeLimit = limit == null || limit <= 0 ? DEFAULT_NOTICE_LIMIT : Math.min(limit, MAX_NOTICE_LIMIT);
        // 多取一条：让调用方能判断还有更多，而不是把取满上限当成「刚好这么多」
        return R.success(extendNoticeService.findByRecipient(recipientId, isRead, isHandle, safeLimit + 1)
                .stream()
                .filter(Objects::nonNull)
                .map(ExtendNoticeMcpConverter::toMcp)
                .toList());
    }
}
