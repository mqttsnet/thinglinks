package com.mqttsnet.thinglinks.video.media.zlm;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.video.dto.media.zlm.ResultForOnPublish;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.HookResultForOnPublish;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 推流鉴权应答默认保留音频轨。
 *
 * <p>{@code enable_audio} 会逐流覆盖流媒体节点自己的 {@code protocol.enable_audio}。它曾是原生
 * boolean 的默认值 false，于是每一路被放行的推流都在告诉节点「关掉音频」——节点日志里
 * 「Got track: PCMA」之后紧跟「Audio disabled, audio track ignored」，音频解出来又被丢掉。
 * 表现是所有 RTP 推流（国标、车载终端、语音对讲）一律只有画面没有声音，而平台侧一切正常。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
class PublishHookKeepsAudioTest {

    @Test
    void successResponseKeepsAudioEnabled() {
        HookResultForOnPublish result = HookResultForOnPublish.SUCCESS();

        assertTrue(result.isEnable_audio(), "放行推流时不能顺手把音频关掉");
        // 节点认的是序列化后的字段名，改名或漏字段都会让节点回落到自己的配置
        assertTrue(JSON.toJSONString(result).contains("\"enable_audio\":true"),
                "应答里要带 enable_audio=true");
    }

    @Test
    void copyingFromBusinessResultDoesNotSilentlyDisableAudio() {
        HookResultForOnPublish result =
                HookResultForOnPublish.getInstance(new ResultForOnPublish());

        assertTrue(result.isEnable_audio(), "业务结果没显式表态时同样保留音频");
    }
}
