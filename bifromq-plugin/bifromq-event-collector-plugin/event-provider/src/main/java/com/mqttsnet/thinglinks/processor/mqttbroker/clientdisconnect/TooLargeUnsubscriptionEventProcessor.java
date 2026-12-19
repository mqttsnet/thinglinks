/*
 * Copyright 2019-present MqttsNet (https://mqttsnet.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.mqttsnet.thinglinks.processor.mqttbroker.clientdisconnect;

import java.util.Map;

import com.baidu.bifromq.plugin.eventcollector.mqttbroker.clientdisconnect.TooLargeUnsubscription;
import com.mqttsnet.thinglinks.processor.AbstractClientEventProcessor;

/**
 * {@link TooLargeUnsubscription} 事件处理器 ── 单次退订 topicFilter 数量超过 broker 上限,断连.
 *
 * @author mqttsnet
 * @since 1.1
 */
public class TooLargeUnsubscriptionEventProcessor extends AbstractClientEventProcessor<TooLargeUnsubscription> {

    @Override
    protected Class<TooLargeUnsubscription> eventClass() {
        return TooLargeUnsubscription.class;
    }

    @Override
    protected void enrichSubtype(Map<String, Object> data, TooLargeUnsubscription event) {
        data.put("max", event.max());
        data.put("actual", event.actual());
    }
}
