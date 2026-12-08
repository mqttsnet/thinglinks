package com.mqttsnet.thinglinks.system.vo.result.system;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 在线用户
 * @author tangyh
 * @since 2024/8/1 15:40
 */
@Data
public class OnlineUsersResultVO {
    private String id;
    private Long loginId;
    private long createTime;
    private List<OnlineTokenResultVO> terminalList;

    /**
     * 用户名;大小写数字下划线
     */
    private String username;

    /**
     * 姓名
     */
    private String nickName;
    /** 创建时间 */
    private LocalDateTime sessionTime;
    private String sessionStr;
    /**  失效时间 */
    private LocalDateTime expireTime;
    private String expireStr;
}
