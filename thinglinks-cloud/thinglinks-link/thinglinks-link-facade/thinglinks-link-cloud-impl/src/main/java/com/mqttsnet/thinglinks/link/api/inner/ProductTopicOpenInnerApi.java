package com.mqttsnet.thinglinks.link.api.inner;

import com.mqttsnet.basic.base.R;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * 产品 Topic 开放接口 HTTP Interface。北向 TOPIC_IDS 桥接模式调本接口反查模板。
 *
 * @author mqttsnet
 * @since 2026-05-06
 */
@HttpExchange("/inner/productTopicOpen")
public interface ProductTopicOpenInnerApi {

    /**
     * 根据 ProductTopic ID 列表批量查 topic 模板字符串。
     */
    @Operation(summary = "北向API批量查询产品Topic", description = "根据ProductTopic ID列表反查topic模板列表")
    @PostExchange(url = "/findTopicsByIds")
    R<List<String>> findTopicsByIds(@RequestBody List<Long> ids);
}
