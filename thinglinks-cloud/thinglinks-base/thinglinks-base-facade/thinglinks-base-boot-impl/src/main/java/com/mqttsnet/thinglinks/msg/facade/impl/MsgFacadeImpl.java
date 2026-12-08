package com.mqttsnet.thinglinks.msg.facade.impl;


import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.msg.biz.MsgBiz;
import com.mqttsnet.thinglinks.msg.facade.MsgFacade;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgPublishVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgSendVO;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;
import com.mqttsnet.thinglinks.base.converter.ExtendNoticeMcpConverter;
import com.mqttsnet.thinglinks.msg.service.ExtendNoticeService;

import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 消息接口
 *
 * @author zuihou
 * @since 2024年09月20日10:37:50
 *
 */
@Service
@RequiredArgsConstructor
public class MsgFacadeImpl implements MsgFacade {
    private final MsgBiz msgBiz;

    private final ExtendNoticeService extendNoticeService;

    /**
     * 根据模板发送消息
     *
     * @param data 发送内容
     * @return
     */
    @Override
    public Boolean sendByTemplate(ExtendMsgSendVO data) {
        return msgBiz.sendByTemplate(data, null);
    }

     /**
      * 发布站内信
      *
      * @param data 发送内容
      * @return
      */
    @Override
    public Boolean publish(ExtendMsgPublishVO data) {
        return msgBiz.publish(data, null);
    }

    /** 站内信条数的缺省值与硬上限 */
    private static final int DEFAULT_NOTICE_LIMIT = 20;
    private static final int MAX_NOTICE_LIMIT = 100;

    @Override
    public R<List<ExtendNoticeMcpResultVO>> listNoticesByNorthbound(Long recipientId, Boolean isRead,
                                                                   Boolean isHandle, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_NOTICE_LIMIT : Math.min(limit, MAX_NOTICE_LIMIT);
            // 多取一条：让调用方能判断还有更多，而不是把取满上限当成「刚好这么多」
            return R.success(extendNoticeService.findByRecipient(recipientId, isRead, isHandle, safeLimit + 1)
                    .stream()
                    .filter(Objects::nonNull)
                    .map(ExtendNoticeMcpConverter::toMcp)
                    .toList());
        } catch (Exception e) {
            return R.fail("查询站内信失败: " + e.getMessage());
        }
    }
}
