package com.mqttsnet.thinglinks.video.dto.media.zlm.hook;

import com.mqttsnet.thinglinks.video.dto.media.zlm.ResultForOnPublish;
import lombok.Getter;
import lombok.Setter;

@Setter
@Getter
public class HookResultForOnPublish extends HookResult {

    /**
     * 是否保留音频轨。
     *
     * <p>默认 true。这个字段会逐流覆盖流媒体节点自己的 {@code protocol.enable_audio} 配置：
     * 若取原生 boolean 的默认值 false，等于平台在每一路推流的鉴权应答里都让节点关掉音频，
     * 节点日志里能看到「Got track: PCMA」之后紧跟一条「Audio disabled, audio track ignored」——
     * 音频明明解出来了又被丢掉。影响的不只是车载终端，国标推流与语音对讲走的是同一条应答。
     * <p>要针对某一路关闭音频，显式 set false，不要依赖默认值。
     */
    private boolean enable_audio = true;
    private boolean enable_mp4;
    private int mp4_max_second;

    private String mp4_save_path;
    private String stream_replace;
    private Integer modify_stamp;

    public HookResultForOnPublish() {
    }

    public HookResultForOnPublish(int code, String msg) {
        setCode(code);
        setMsg(msg);
    }

    public static HookResultForOnPublish SUCCESS() {
        return new HookResultForOnPublish(0, "success");
    }

    public static HookResultForOnPublish getInstance(ResultForOnPublish resultForOnPublish) {
        HookResultForOnPublish successResult = new HookResultForOnPublish(0, "success");
        successResult.setEnable_audio(resultForOnPublish.isEnable_audio());
        successResult.setEnable_mp4(resultForOnPublish.isEnable_mp4());
        successResult.setModify_stamp(resultForOnPublish.getModify_stamp());
        successResult.setStream_replace(resultForOnPublish.getStream_replace());
        successResult.setMp4_max_second(resultForOnPublish.getMp4_max_second());
        successResult.setMp4_save_path(resultForOnPublish.getMp4_save_path());
        return successResult;
    }

    @Override
    public String toString() {
        return "HookResultForOnPublish{" +
               "enable_audio=" + enable_audio +
               ", enable_mp4=" + enable_mp4 +
               ", mp4_max_second=" + mp4_max_second +
               ", mp4_save_path='" + mp4_save_path + '\'' +
               ", stream_replace='" + stream_replace + '\'' +
               ", modify_stamp='" + modify_stamp + '\'' +
               '}';
    }
}
