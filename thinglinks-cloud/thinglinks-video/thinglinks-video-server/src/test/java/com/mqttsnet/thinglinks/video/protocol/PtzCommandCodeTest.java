package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.gb28181.cmd.PTZCommander;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 前端控制指令码不能互相撞车。
 *
 * <p>这条测试钉的是一个可证伪的事实：字节 3 是设备区分命令的唯一依据，
 * 两条语义不同的命令用同一个指令码，设备就无从分辨。修之前这里撞了四组——
 * 0x80 同时是巡航开始与扫描开始，0x81 同时是预置位设置、巡航加点与扫描左边界，
 * 0x82 同时是预置位调用、巡航设速度与扫描右边界，0x88/0x89 同时是巡航起停与辅助开关。</p>
 *
 * <p>撞码是可以脱离标准原文判定的，所以本测试永久有效；
 * 而「某条命令的正确取值是多少」要对标准或实机抓包，不在这里断言。</p>
 *
 * @author mqttsnet
 */
class PtzCommandCodeTest {

    @Test
    void 指令码两两不重复() throws IllegalAccessException {
        Map<Integer, List<String>> byCode = new HashMap<>();
        for (Field f : PTZCommander.class.getDeclaredFields()) {
            if (!f.getName().startsWith("CMD_")) {
                continue;
            }
            assertTrue(Modifier.isStatic(f.getModifiers()) && f.getType() == int.class,
                    f.getName() + " 应当是 static int");
            f.setAccessible(true);
            int code = f.getInt(null);
            byCode.computeIfAbsent(code, k -> new ArrayList<>()).add(f.getName());
        }

        assertTrue(byCode.size() >= 15, "指令码常量少于预期，实际 " + byCode.size() + " 个");

        List<String> collisions = byCode.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> String.format("0x%02X 被 %s 共用", e.getKey(), e.getValue()))
                .toList();
        if (!collisions.isEmpty()) {
            fail("指令码撞车:\n  " + String.join("\n  ", collisions));
        }
    }

    @Test
    void 指令码落在扩展命令段() throws IllegalAccessException {
        for (Field f : PTZCommander.class.getDeclaredFields()) {
            if (!f.getName().startsWith("CMD_")) {
                continue;
            }
            f.setAccessible(true);
            int code = f.getInt(null);
            // 字节3 的低段是方向与变倍的位域（bit0 缩小 / bit1 放大 / bit2 下 / bit3 上 / bit4 左 / bit5 右），
            // 预置位以后的扩展命令必须落在 0x80 以上，否则会被设备当成一次云台移动。
            assertTrue(code >= 0x80 && code <= 0xFF,
                    String.format("%s = 0x%02X 落进了方向位域段", f.getName(), code));
        }
    }

    @Test
    void 校验码与字节布局() throws Exception {
        PTZCommander commander = newBareCommander();
        String cmd = invokeBuild(commander, 0x84, 2, 7);

        assertEquals(16, cmd.length(), "A50F 指令是 8 字节 16 个十六进制字符");
        assertTrue(cmd.startsWith("A50F01"), "实际: " + cmd);
        assertEquals("84", cmd.substring(6, 8), "字节3 应是指令码");
        assertEquals("02", cmd.substring(8, 10), "字节4 应是数据1");
        assertEquals("07", cmd.substring(10, 12), "字节5 应是数据2");
        assertEquals("00", cmd.substring(12, 14), "字节6 必须为 0，低 4 位是地址高 4 位，写脏了设备按错地址解码");

        int sum = 0;
        for (int i = 0; i < 7; i++) {
            sum += Integer.parseInt(cmd.substring(i * 2, i * 2 + 2), 16);
        }
        assertEquals(String.format("%02X", sum % 0x100), cmd.substring(14, 16), "校验码不对: " + cmd);
    }

    @Test
    void 速度不再污染地址高位() throws Exception {
        PTZCommander commander = newBareCommander();
        // speed=50 → 0x32。若写满字节6，地址会从 0x001 变成 0x201，设备静默丢弃。
        String cmd = invokeBuild(commander, 0x8A, 1, 50);

        assertEquals("32", cmd.substring(10, 12), "速度应落在数据2");
        assertEquals("00", cmd.substring(12, 14), "字节6 仍被写脏: " + cmd);
    }

    /**
     * 指令拼装是纯函数，不碰任何依赖，所以构造时把依赖全传 null。
     */
    private PTZCommander newBareCommander() throws Exception {
        var ctor = PTZCommander.class.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return (PTZCommander) ctor.newInstance(new Object[ctor.getParameterCount()]);
    }

    private String invokeBuild(PTZCommander commander, int cmdCode, int data1, int data2) throws Exception {
        var m = PTZCommander.class.getDeclaredMethod("buildFrontEndCommand", int.class, int.class, int.class);
        m.setAccessible(true);
        return (String) m.invoke(commander, cmdCode, data1, data2);
    }
}
