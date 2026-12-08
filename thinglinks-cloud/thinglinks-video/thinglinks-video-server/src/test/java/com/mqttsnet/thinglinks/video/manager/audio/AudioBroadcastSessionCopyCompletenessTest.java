package com.mqttsnet.thinglinks.video.manager.audio;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 钉住「会话拷贝不漏字段」。
 *
 * <p>{@code copySession} 是逐字段的 builder 拷贝，给会话加字段而忘了在这里加一行，
 * 编译、单测、日志一律无异常，只是那个字段在第一次落库时被悄悄清空。
 * 真出过一次：对讲会话的接入协议就是这么丢的，表现是车载终端的对讲被当成国标处理。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
class AudioBroadcastSessionCopyCompletenessTest {

    @Test
    @DisplayName("copySession 必须逐字段搬运，不能漏")
    void copySessionCarriesEveryField() throws Exception {
        AudioBroadcastSession source = new AudioBroadcastSession();
        List<Field> fields = new ArrayList<>();
        for (Field field : AudioBroadcastSession.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            field.set(source, distinctValue(field));
            fields.add(field);
        }

        AudioBroadcastSession copy = AudioBroadcastManager.copySession(source);

        List<String> dropped = new ArrayList<>();
        for (Field field : fields) {
            Object expected = field.get(source);
            Object actual = field.get(copy);
            if (expected == null ? actual != null : !expected.equals(actual)) {
                dropped.add(field.getName());
            }
        }
        assertTrue(dropped.isEmpty(),
                "copySession 漏了这些字段（加字段时同步补一行即可）: " + dropped);
    }

    /** 给每个字段塞一个与默认值不同的取值，漏拷才会被比出来。 */
    private static Object distinctValue(Field field) {
        Class<?> type = field.getType();
        if (type == String.class) return "v-" + field.getName();
        if (type == boolean.class || type == Boolean.class) return Boolean.TRUE;
        if (type == int.class || type == Integer.class) return 7;
        if (type == long.class || type == Long.class) return 7L;
        if (type.isEnum()) {
            Object[] constants = type.getEnumConstants();
            return constants[constants.length - 1];
        }
        try {
            // 引用类型只要求「同一个实例被搬过去」，不需要认识它的内部结构
            return type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException noDefaultConstructor) {
            // 落到下面报错，提示补上取值
        }
        throw new IllegalStateException(
                "会话新增了没见过的字段类型，请在这里补上取值: "
                        + field.getName() + " (" + type.getName() + ")");
    }
}
