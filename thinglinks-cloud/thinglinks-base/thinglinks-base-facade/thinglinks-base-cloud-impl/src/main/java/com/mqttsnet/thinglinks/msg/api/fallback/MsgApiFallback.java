package com.mqttsnet.thinglinks.msg.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgPublishVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgSendVO;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;

import java.util.List;

/**
 * 熔断
 *
 * @author zuihou
 * @date 2019/07/25
 */
public class MsgApiFallback implements MsgApi {
    @Override
    public R<Boolean> sendByTemplate(ExtendMsgSendVO data) {
        return R.timeout();
    }

     @Override
    public R<Boolean> publish(ExtendMsgPublishVO data) {
        return R.timeout();
    }

    @Override
    public R<List<ExtendNoticeMcpResultVO>> listNoticesByNorthbound(Long recipientId, Boolean isRead,
                                                                   Boolean isHandle, Integer limit) {
        return R.timeout();
    }
}
