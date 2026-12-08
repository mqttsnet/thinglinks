package com.mqttsnet.basic.dinger.content;

import com.mqttsnet.basic.dinger.properties.FeiShuProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 飞书通知请求体
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class FeiShuInfoReq {

    private FeiShuProperties feiShuProperties;

    private FeiShuInfo feiShuInfo;

}
