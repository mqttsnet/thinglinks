package com.mqttsnet.basic.cache.stream;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Redis Stream 基础操作。
 *
 * <p>用 {@link StringRedisTemplate} 而非通用 RedisTemplate：Stream 的字段值以纯字符串写入，
 * 不带类型信息，避免序列化器在读回时因缺少类型元数据而失败。
 *
 * <p>写入统一带近似裁剪（{@code MAXLEN ~}），使 Stream 长度维持在上限附近；
 * 近似裁剪只在整节点边界回收，代价远低于精确裁剪，对推送类消息足够。
 *
 * @author mqttsnet
 */
@Slf4j
public class RedisStreamOps {

    private final StringRedisTemplate stringRedisTemplate;

    public RedisStreamOps(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * 追加一条消息，并按上限近似裁剪。
     *
     * @param streamKey stream 键
     * @param body      消息体
     * @param maxLen    保留的最大条数（近似）
     * @return 消息 ID；失败返回 null
     */
    public String add(String streamKey, Map<String, String> body, long maxLen) {
        try {
            RecordId id = stringRedisTemplate.opsForStream()
                    .add(MapRecord.create(streamKey, body).withId(RecordId.autoGenerate()));
            stringRedisTemplate.opsForStream().trim(streamKey, maxLen, true);
            return id == null ? null : id.getValue();
        } catch (Exception e) {
            log.warn("[redis-stream] add failed key={} cause={}", streamKey, e.getMessage());
            return null;
        }
    }

    /**
     * 确保消费组存在。
     *
     * <p>Stream 不存在时先以 {@code MKSTREAM} 语义创建；组已存在会抛 BUSYGROUP，此处按幂等处理。
     *
     * @return 组已就绪返回 true
     */
    public boolean ensureGroup(String streamKey, String group) {
        try {
            stringRedisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0"), group);
            return true;
        } catch (Exception e) {
            String msg = String.valueOf(e.getMessage());
            if (msg.contains("BUSYGROUP")) {
                return true;
            }
            log.warn("[redis-stream] createGroup failed key={} group={} cause={}", streamKey, group, msg);
            return false;
        }
    }

    /**
     * 以消费组身份阻塞读取新消息。
     *
     * @param streamKey stream 键
     * @param group     消费组
     * @param consumer  消费者名（同组内需唯一）
     * @param count     单次最多读取条数
     * @param block     阻塞时长
     * @return 读到的消息；无消息或异常时返回空列表
     */
    public List<MapRecord<String, Object, Object>> readGroup(String streamKey, String group, String consumer,
                                                             int count, Duration block) {
        try {
            List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream()
                    .read(Consumer.from(group, consumer),
                            StreamReadOptions.empty().count(count).block(block),
                            StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
            return records == null ? Collections.emptyList() : records;
        } catch (Exception e) {
            log.warn("[redis-stream] readGroup failed key={} group={} cause={}", streamKey, group, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 确认消息已处理，使其移出 pending 列表。
     */
    public void ack(String streamKey, String group, RecordId... recordIds) {
        if (recordIds == null || recordIds.length == 0) {
            return;
        }
        try {
            stringRedisTemplate.opsForStream().acknowledge(streamKey, group, recordIds);
        } catch (Exception e) {
            log.warn("[redis-stream] ack failed key={} group={} cause={}", streamKey, group, e.getMessage());
        }
    }

    /**
     * 删除整个 Stream，用于节点优雅下线时清理自己的通道。
     */
    public void delete(String streamKey) {
        try {
            stringRedisTemplate.delete(streamKey);
        } catch (Exception e) {
            log.warn("[redis-stream] delete failed key={} cause={}", streamKey, e.getMessage());
        }
    }
}
