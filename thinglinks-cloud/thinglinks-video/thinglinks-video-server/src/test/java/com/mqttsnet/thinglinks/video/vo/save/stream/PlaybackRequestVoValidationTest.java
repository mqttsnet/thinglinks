package com.mqttsnet.thinglinks.video.vo.save.stream;

import jakarta.validation.constraints.AssertTrue;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaybackRequestVoValidationTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 8, 30, 10, 0);

    @Test
    void playbackDownloadAndRecordQueryRequireStrictlyIncreasingTimeRanges() throws Exception {
        assertTimeRangeContract(PlaybackSaveVO.builder()
                        .startTime(START).endTime(START).build(),
                PlaybackSaveVO.builder().startTime(START).endTime(START.plusSeconds(1)).build(),
                PlaybackSaveVO.builder().startTime(null).endTime(START).build());
        assertTimeRangeContract(DownloadSaveVO.builder()
                        .startTime(START).endTime(START.minusSeconds(1)).build(),
                DownloadSaveVO.builder().startTime(START).endTime(START.plusSeconds(1)).build(),
                DownloadSaveVO.builder().startTime(START).endTime(null).build());
        assertTimeRangeContract(RecordQuerySaveVO.builder()
                        .startTime(START).endTime(START).build(),
                RecordQuerySaveVO.builder().startTime(START).endTime(START.plusSeconds(1)).build(),
                RecordQuerySaveVO.builder().startTime(null).endTime(null).build());
    }

    private void assertTimeRangeContract(Object invalid,
                                         Object valid,
                                         Object incomplete) throws Exception {
        Method validator = invalid.getClass().getMethod("isTimeRangeValid");
        AssertTrue constraint = validator.getAnnotation(AssertTrue.class);

        assertNotNull(constraint, "时间区间方法必须参与 Bean Validation");
        assertEquals("结束时间必须晚于开始时间", constraint.message());
        assertFalse((boolean) validator.invoke(invalid));
        assertTrue((boolean) validator.invoke(valid));
        assertTrue((boolean) validator.invoke(incomplete), "空值由已有 @NotNull 约束负责");
    }
}
