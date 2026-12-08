package com.mqttsnet.thinglinks.video.jt1078.session;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Description:
 * 等 0x9205 的应答 0x1205。
 *
 * <p>按「手机号 + 平台那条 0x9205 的流水号」登记：终端在 0x1205 里回填的应答流水号
 * 是把应答认回请求的唯一依据，同一台车并发查两次也不会串。
 *
 * <p><b>只在本副本内存里。</b>这是对的：0x9205 是经终端那条已建立的信令连接发出去的，
 * 应答必然从同一条连接回来，也就必然落在同一个副本。发不出去的情况（连接不在本副本）
 * 在下发那一步就已经返回失败，走不到这里。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
@Slf4j
@Component
public class Jt1078ResourceListAwaiter {

    private final Map<String, CompletableFuture<Jt1078AvResourceCodec.ResourceList>> pending =
            new ConcurrentHashMap<>();

    /**
     * 在下发之前登记等待位。
     *
     * @param simNumber   终端手机号
     * @param serialNo    本次 0x9205 的流水号
     * @return 等待句柄
     */
    public CompletableFuture<Jt1078AvResourceCodec.ResourceList> register(String simNumber, int serialNo) {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> future = new CompletableFuture<>();
        pending.put(key(simNumber, serialNo), future);
        return future;
    }

    /**
     * 应答到了。
     *
     * @param simNumber 终端手机号
     * @param result    解析结果
     * @return 命中了在等的请求返回 true；没人等返回 false
     */
    public boolean complete(String simNumber, Jt1078AvResourceCodec.ResourceList result) {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> future =
                pending.remove(key(simNumber, result.replySerialNo()));
        if (future == null) {
            return false;
        }
        return future.complete(result);
    }

    /**
     * 放弃等待并撤掉登记。超时或下发失败时调用，避免等待位一直挂着。
     *
     * @param simNumber 终端手机号
     * @param serialNo  本次 0x9205 的流水号
     */
    public void cancel(String simNumber, int serialNo) {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> future = pending.remove(key(simNumber, serialNo));
        if (future != null) {
            future.cancel(false);
        }
    }

    /**
     * 等一次应答。
     *
     * @param simNumber 终端手机号
     * @param serialNo  本次 0x9205 的流水号
     * @param future    {@link #register} 的返回值
     * @param timeout   等待上限
     * @return 应答；超时或被打断返回空
     */
    public Optional<Jt1078AvResourceCodec.ResourceList> await(
            String simNumber, int serialNo,
            CompletableFuture<Jt1078AvResourceCodec.ResourceList> future, Duration timeout) {
        try {
            return Optional.of(future.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException timedOut) {
            log.warn("[JT1078] 等待音视频资源列表超时: sim={}, 流水号={}, 上限={}ms",
                    simNumber, serialNo, timeout.toMillis());
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException | java.util.concurrent.CancellationException failure) {
            return Optional.empty();
        } finally {
            cancel(simNumber, serialNo);
        }
    }

    /**
     * 在等的请求数。
     *
     * @return 尚未完成或撤销的等待位数量
     */
    public int pendingCount() {
        return pending.size();
    }

    private static String key(String simNumber, int serialNo) {
        return simNumber + "#" + serialNo;
    }
}
