package com.mqttsnet.thinglinks.msg.api;


import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgPublishVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgSendVO;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

/**
 * 文件接口
 *
 * @author zuihou
 * @date 2019/06/21
 */
@HttpExchange
public interface MsgApi {

    /**
     * 根据模板发送消息
     *
     * @param data 发送内容
     * @return
     */
    @Operation(summary = "根据模板发送消息", description = "根据模板发送消息")
    @PostExchange("/inner/extendMsg/sendByTemplate")
    R<Boolean> sendByTemplate(@RequestBody ExtendMsgSendVO data);

    /**
     * 发布站内信
     *
     * @param data 发送内容
     * @return
     */
    @Operation(summary = "发布站内信", description = "发布站内信")
    @PostExchange("/inner/extendMsg/publish")
    R<Boolean> publish(@RequestBody ExtendMsgPublishVO data);

    /**
     * 查某人的站内信与公告
     */
    @Operation(summary = "查站内信与公告", description = "按收件人查，只读")
    @GetExchange("/inner/extendMsg/listNotices")
    R<List<ExtendNoticeMcpResultVO>> listNoticesByNorthbound(
            @RequestParam("recipientId") Long recipientId,
            @RequestParam(value = "isRead", required = false) Boolean isRead,
            @RequestParam(value = "isHandle", required = false) Boolean isHandle,
            @RequestParam(value = "limit", required = false) Integer limit);
}
