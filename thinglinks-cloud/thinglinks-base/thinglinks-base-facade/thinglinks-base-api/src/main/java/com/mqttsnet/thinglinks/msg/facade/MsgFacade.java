package com.mqttsnet.thinglinks.msg.facade;


import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgPublishVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendMsgSendVO;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;

import java.util.List;

/**
 * 消息接口
 *
 * @author zuihou
 * @since 2024年09月20日10:37:50
 *
 */
public interface MsgFacade {

    /**
     * 根据模板发送消息
     *
     * @param data 发送内容
     * @return
     */
    Boolean sendByTemplate(ExtendMsgSendVO data);

     /**
      * 发布站内信
      *
      * @param data 发送内容
      * @return
      */
    Boolean publish(ExtendMsgPublishVO data);

    /**
     * 内部接口-查某人的站内信与公告，按创建时间倒序。
     *
     * <p><b>本接口只读</b>：本 Facade 的另外两个方法是发送与发布，那两条不对只读调用方开放。
     *
     * <p>{@code recipientId} 不可省——省了就会读到别人的站内信。
     *
     * @param recipientId 收件人（员工id），必填
     * @param isRead      是否已读，可空表示不限
     * @param isHandle    是否已处理，可空表示不限
     * @param limit       返回条数上限，可空
     * @return {@link R} 通知清单
     */
    R<List<ExtendNoticeMcpResultVO>> listNoticesByNorthbound(Long recipientId, Boolean isRead,
                                                            Boolean isHandle, Integer limit);
}
