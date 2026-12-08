package com.mqttsnet.thinglinks.common.ws.cluster;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.cache.ws.WsStreamKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.MapRecord;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 消费本节点的 WebSocket 推送 Stream。
 *
 * <p>每个节点只读自己的 Stream（键中含 nodeId），投递方已按注册表定位到本节点，
 * 因此读到的消息都归本节点处理，无需再判断归属。
 *
 * <p>使用消费组而非直接读取：组会记录读取位点，节点重连 Redis 后从上次位置继续，
 * 不会把历史消息重放一遍。位点由 Redis 保存，与本进程的内存状态无关。
 *
 * <p>进程崩溃时残留在 pending 中的消息不再重投——节点重启后标识变化，用的已是另一条
 * Stream。推送本就是 best-effort，客户端另有主动拉取兜底。
 *
 * @author mqttsnet
 */
@Slf4j
public class WsStreamConsumer implements Runnable {

    /** 单次拉取条数 */
    private static final int BATCH = 32;
    /** 阻塞读取时长，兼顾实时性与空转开销 */
    private static final Duration BLOCK = Duration.ofSeconds(2);

    private final RedisStreamOps streamOps;
    private final String streamKey;
    private final String consumerName;
    private final WsClusterPusher.LocalDelivery localDelivery;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private Thread worker;

    public WsStreamConsumer(RedisStreamOps streamOps, String modular, String bizTable,
                            String nodeId, WsClusterPusher.LocalDelivery localDelivery) {
        this.streamOps = streamOps;
        this.streamKey = WsStreamKeys.streamKey(modular, bizTable, nodeId);
        this.consumerName = nodeId;
        this.localDelivery = localDelivery;
    }

    /**
     * 启动消费线程。重复调用无副作用。
     */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        streamOps.ensureGroup(streamKey, WsStreamKeys.CONSUMER_GROUP);
        worker = new Thread(this, "ws-stream-consumer");
        worker.setDaemon(true);
        worker.start();
        log.info("[ws-cluster] Stream 消费启动 stream={} group={}", streamKey, WsStreamKeys.CONSUMER_GROUP);
    }

    /**
     * 停止消费并清理本节点的 Stream。
     */
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (worker != null) {
            worker.interrupt();
        }
        streamOps.delete(streamKey);
        log.info("[ws-cluster] Stream 消费停止 stream={}", streamKey);
    }

    @Override
    public void run() {
        while (running.get()) {
            try {
                List<MapRecord<String, Object, Object>> records =
                        streamOps.readGroup(streamKey, WsStreamKeys.CONSUMER_GROUP, consumerName, BATCH, BLOCK);
                if (records.isEmpty()) {
                    continue;
                }
                for (MapRecord<String, Object, Object> record : records) {
                    try {
                        dispatch(record);
                    } catch (Exception e) {
                        log.warn("[ws-cluster] 消息处理失败 id={} cause={}", record.getId(), e.getMessage());
                    } finally {
                        // 无论处理成功与否都确认：推送是 best-effort，
                        // 留在 pending 中反复重试只会积压，客户端另有主动拉取兜底
                        streamOps.ack(streamKey, WsStreamKeys.CONSUMER_GROUP, record.getId());
                    }
                }
            } catch (Exception e) {
                if (!running.get()) {
                    break;
                }
                log.warn("[ws-cluster] Stream 消费异常，稍后重试 cause={}", e.getMessage());
                sleepQuietly();
            }
        }
    }

    private void dispatch(MapRecord<String, Object, Object> record) {
        Map<Object, Object> value = record.getValue();
        String principal = str(value.get(WsClusterPusher.FIELD_PRINCIPAL));
        if (principal == null) {
            return;
        }
        // 空串还原为 null:Stream 字段不能为 null,投递方以空串代替(见 WsClusterPusher),
        // 不还原的话同一条消息经本节点直推是 null、跨节点是空串,客户端收到的报文会不一致
        localDelivery.deliver(WsPrincipal.of(str(value.get(WsClusterPusher.FIELD_TENANT_ID)), principal),
                emptyToNull(str(value.get(WsClusterPusher.FIELD_TYPE))),
                emptyToNull(str(value.get(WsClusterPusher.FIELD_PAYLOAD))));
    }

    private static String str(Object o) {
        return Objects.isNull(o) ? null : o.toString();
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(1000L);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
