package com.mqttsnet.thinglinks.video.contract;

import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VideoTalkExceptionCodeContractTest {

    @Test
    void talkExceptionCodesAndMessagesMatchTheFrozenContract() {
        Map<BusinessExceptionCode, ExpectedContract> expected = Map.of(
                BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                new ExpectedContract(109_001_001, "设备未响应对讲请求（等待 INVITE 超时）"),
                BusinessExceptionCode.VIDEO_TALK_DEVICE_REJECTED,
                new ExpectedContract(109_001_002, "设备拒绝对讲（回 4xx 或 Result 非 OK）"),
                BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED,
                new ExpectedContract(109_002_001, "通道不支持对讲（talkCapability 为假）"),
                BusinessExceptionCode.VIDEO_TALK_SESSION_CONFLICT,
                new ExpectedContract(109_002_002, "该通道已有对讲会话进行中"),
                BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE,
                new ExpectedContract(109_002_003, "无可用流媒体节点"),
                BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED,
                new ExpectedContract(109_002_004, "对讲需要先开始实时预览"),
                BusinessExceptionCode.VIDEO_TALK_PUBLISH_CREDENTIAL_INVALID,
                new ExpectedContract(109_002_005, "推流凭据无效或已过期"),
                BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                new ExpectedContract(109_002_006, "会话不存在或已被新会话取代")
        );

        Map<BusinessExceptionCode, ExpectedContract> actual = expected.keySet().stream()
                .collect(Collectors.toMap(Function.identity(),
                        code -> new ExpectedContract(code.getCode(), code.getMsg())));

        assertEquals(expected, actual);
    }

    @Test
    void everyBusinessExceptionCodeHasAUniqueNumericValue() {
        Set<Integer> uniqueCodes = Arrays.stream(BusinessExceptionCode.values())
                .map(BusinessExceptionCode::getCode)
                .collect(Collectors.toCollection(HashSet::new));

        assertEquals(BusinessExceptionCode.values().length, uniqueCodes.size());
    }

    private record ExpectedContract(int code, String message) {
    }
}
