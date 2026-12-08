package com.mqttsnet.thinglinks.video.media;

import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.abl.AblMediaNodeServiceImpl;
import com.mqttsnet.thinglinks.video.media.zlm.ZlmMediaNodeServiceImpl;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 两种媒体节点的截图语义边界。
 *
 * <p>钉的是一个**不会被任何运行时报错暴露**的问题：
 * {@code getSnapshot} 的签名带 {@code targetPath}/{@code fileName}，是按 ABL 的
 * 「服务端写到指定路径」设计的；而 ZLM 的 {@code getSnap} 是内联返回 JPEG。
 * ZLM 实现若照抄 ABL 的形状，会把图片字节当 JSON 解析、恒失败、恒返回 null，
 * 调用方拿到的是一个「成功了但没有图」的空值。</p>
 *
 * <p>现在 ZLM 走 {@code getSnapshotImage}，旧签名当场抛出并说明改用哪个——
 * 若改成「返回拼出来的路径」，这条会红。</p>
 *
 * @author mqttsnet
 */
class SnapshotNodeContractTest {

    @Test
    void zlmRejectsPathWritingSnapshotInsteadOfReturningNull() throws Exception {
        ZlmMediaNodeServiceImpl zlm = instantiate(ZlmMediaNodeServiceImpl.class);

        UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class,
                () -> zlm.getSnapshot(new VideoMediaServer(), "rtp", "s1", 5, "/tmp", "a.jpg"));

        assertTrue(ex.getMessage().contains("getSnapshotImage"),
                "提示要指出改用哪个方法，否则下一个人还得再查一遍: " + ex.getMessage());
    }

    @Test
    void ablRejectsInlineSnapshot() throws Exception {
        AblMediaNodeServiceImpl abl = instantiate(AblMediaNodeServiceImpl.class);

        assertThrows(UnsupportedOperationException.class,
                () -> abl.getSnapshotImage(new VideoMediaServer(), "rtp", "s1", 5));
    }

    /** 只测纯粹的语义边界，不碰任何依赖，构造时全传 null。 */
    private <T> T instantiate(Class<T> type) throws Exception {
        Constructor<?> ctor = type.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return type.cast(ctor.newInstance(new Object[ctor.getParameterCount()]));
    }
}
