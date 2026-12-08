package com.mqttsnet.thinglinks.video.controller;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.thinglinks.video.controller.device.DeviceControlController;
import com.mqttsnet.thinglinks.video.controller.device.PtzController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 云台与设备控制的写接口必须带 {@link WebLog}。
 *
 * <p>平台的操作审计走 {@code @WebLog} → {@code SysLogEvent} → {@code SysLogListener}
 * → {@code LogFacade.save} → {@code base_operation_log}，全仓 326 处在用。
 * 这两个控制器不加的话，**「谁在什么时候转了哪个云台」查不到**——
 * 而云台和布防撤防恰恰是最需要留痕的操作。</p>
 *
 * <p>这条测试防的是新增端点时漏加：控制类接口不留痕，出了事只能靠猜。</p>
 *
 * @author mqttsnet
 */
class ControlAuditAnnotationTest {

    @ParameterizedTest(name = "{0} 的写接口都带 @WebLog")
    @ValueSource(classes = {PtzController.class, DeviceControlController.class})
    void writeEndpointsCarryAuditAnnotation(Class<?> controller) {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (Method m : controller.getDeclaredMethods()) {
            if (!isWriteEndpoint(m)) {
                continue;
            }
            checked++;
            if (!m.isAnnotationPresent(WebLog.class)) {
                missing.add(m.getName());
            }
        }

        assertTrue(checked > 0, controller.getSimpleName() + " 没扫到任何写接口，测试本身失效了");
        if (!missing.isEmpty()) {
            fail(controller.getSimpleName() + " 下列写接口缺 @WebLog，操作不会留痕: " + missing);
        }
    }

    @ParameterizedTest(name = "{0} 的审计描述不为空")
    @ValueSource(classes = {PtzController.class, DeviceControlController.class})
    void auditDescriptionIsNotBlank(Class<?> controller) {
        for (Method m : controller.getDeclaredMethods()) {
            WebLog webLog = m.getAnnotation(WebLog.class);
            if (webLog == null) {
                continue;
            }
            assertFalse(webLog.value().isBlank(),
                    controller.getSimpleName() + "." + m.getName() + " 的审计描述是空的，审计行看不出干了什么");
        }
    }

    @Test
    void requestParamsAreRecordedSoOperatorCanTellWhichCamera() {
        // request 默认 true，切面才会把 deviceIdentification / channelIdentification / 命令
        // 记进审计行的 params。谁把它关成 false，审计就只剩「有人转了个云台」。
        for (Class<?> controller : new Class<?>[]{PtzController.class, DeviceControlController.class}) {
            for (Method m : controller.getDeclaredMethods()) {
                WebLog webLog = m.getAnnotation(WebLog.class);
                if (webLog == null) {
                    continue;
                }
                assertTrue(webLog.request(),
                        controller.getSimpleName() + "." + m.getName()
                                + " 关掉了 request，审计行不会记设备与通道");
            }
        }
    }

    private boolean isWriteEndpoint(Method m) {
        return m.isAnnotationPresent(PostMapping.class)
                || m.isAnnotationPresent(PutMapping.class)
                || m.isAnnotationPresent(DeleteMapping.class);
    }
}
