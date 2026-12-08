package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.manager.jt1078.VideoInstanceIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多副本下的节点标识。
 *
 * <p>JT1078 的连接是 Netty Channel，只活在某一个 JVM 的内存里，而在线状态写在共享 Redis。
 * 设备连在 A 副本、点播请求打到 B 副本是多副本部署下的常态——
 * 若 B 副本一律报「终端不在线」，而界面上那台设备明明显示在线，
 * 运维会去查设备和网络，真正原因却是请求落错了副本。</p>
 *
 * <p>节点标识就是用来区分这三种情况的：Redis 里没有（真离线）、
 * 记的是本副本（陈旧记录）、记的是别的副本（路由问题）。</p>
 *
 * @author mqttsnet
 */
class Jt1078MultiReplicaDiagnosisTest {

    @Test
    void nodeIdIsStableWithinTheProcess() {
        VideoInstanceIdentity identity = new VideoInstanceIdentity();

        String first = identity.nodeId();
        assertNotNull(first);
        assertFalse(first.isBlank(), "节点标识不能是空串——空串会让所有副本互相认成自己");
        assertEquals(first, identity.nodeId(), "同一进程内节点标识必须稳定");
    }

    @Test
    void isSelfRecognisesOwnNodeOnly() {
        VideoInstanceIdentity identity = new VideoInstanceIdentity();

        assertTrue(identity.isSelf(identity.nodeId()));
        assertFalse(identity.isSelf("some-other-host@10.0.0.9"));
    }

    @Test
    void nullOwnerIsNotTreatedAsAnotherReplica() {
        // 存量记录没有 instanceId 字段（本次之前写入的）。把 null 当成「别的副本」的话，
        // 升级后所有存量连接都会被报成「连在别处」，而它们其实就在本副本上。
        // 语义定为「未知持有者按本副本处理」——最坏结果是清掉一条本来就该清的陈旧记录。
        VideoInstanceIdentity identity = new VideoInstanceIdentity();

        assertFalse(identity.isSelf(null), "isSelf(null) 必须是 false，由调用方单独处理未知持有者");
    }

    @Test
    void differentIdentitiesAgreeOnTheSameProcess() {
        // 两个实例对象代表同一个 JVM，标识必须一致——
        // 不一致的话「陈旧记录」会被误判成「别的副本」，永远清理不掉。
        assertEquals(new VideoInstanceIdentity().nodeId(), new VideoInstanceIdentity().nodeId());
    }
}
