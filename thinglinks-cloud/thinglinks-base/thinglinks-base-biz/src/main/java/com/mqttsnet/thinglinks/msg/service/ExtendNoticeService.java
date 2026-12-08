package com.mqttsnet.thinglinks.msg.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.msg.entity.ExtendNotice;
import com.mqttsnet.thinglinks.msg.vo.query.ExtendNoticePageQuery;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeResultVO;

import java.util.List;


/**
 * <p>
 * 业务接口
 * 通知表
 * </p>
 *
 * @author mqttsnet
 * @date 2022-07-04 15:51:37
 * @create [2022-07-04 15:51:37] [mqttsnet]
 */
public interface ExtendNoticeService extends SuperService<Long, ExtendNotice> {

    /**
     * 分页查询
     *
     * @param page
     * @param params
     * @return
     */
    IPage<ExtendNoticeResultVO> page(IPage<ExtendNoticeResultVO> page, PageParams<ExtendNoticePageQuery> params);

    /**
     * 标记 已读
     *
     * @param noticeIds
     * @param employeeId
     * @return
     */
    Boolean mark(List<Long> noticeIds, Long employeeId);

    /**
     * 删除我的通知
     *
     * @param noticeIds
     * @return
     */
    Boolean deleteMyNotice(List<Long> noticeIds);

    /**
     * 查某个收件人的站内信与公告，按发送时间倒序。
     *
     * <p><b>另立一条方法而不是去补 {@link #page}</b>：那条的实现是 {@code return null} 的空壳，
     * 签名也是给控制台分页用的。这里要的是「按收件人限定 + 只读」的窄查询，
     * 收件人不可省——省了就会读到别人的站内信。
     *
     * @param recipientId 收件人（员工id），不可为空
     * @param isRead      是否已读，为空表示不限
     * @param isHandle    是否已处理，为空表示不限
     * @param limit       返回条数上限
     * @return 通知列表，按发送时间倒序
     */
    List<ExtendNotice> findByRecipient(Long recipientId, Boolean isRead, Boolean isHandle, int limit);
}
