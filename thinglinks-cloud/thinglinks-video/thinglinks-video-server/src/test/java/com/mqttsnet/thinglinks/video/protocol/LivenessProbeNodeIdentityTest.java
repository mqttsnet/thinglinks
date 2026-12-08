package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeIdentity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 存活探测分片标识的约束。
 *
 * <p>只钉两件事：同机不同端口必须互不相同（否则分片静默退化成单节点），
 * 以及同一进程内取值稳定（分片下标靠它算，中途变了会让设备在副本间来回漂移）。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
class LivenessProbeNodeIdentityTest {

    /**
     * 同机多副本的主机名和 IP 完全一样，端口是唯一能区分它们的东西。
     * 这条不成立时节点表只会留下一条记录，两个副本都以为自己是唯一节点，各探全量。
     */
    @Test
    @DisplayName("同机不同端口的副本标识不同")
    void differentPortsYieldDifferentNodeIds() {
        String first = new LivenessProbeNodeIdentity(18796).nodeId();
        String second = new LivenessProbeNodeIdentity(18797).nodeId();

        assertNotEquals(first, second);
        assertTrue(first.endsWith(":18796"), "标识应以端口结尾: " + first);
        assertTrue(second.endsWith(":18797"), "标识应以端口结尾: " + second);
    }

    /** 分片下标每轮重算，标识必须在进程生命周期内稳定，否则设备会在副本间漂移。 */
    @Test
    @DisplayName("同端口重复取值稳定")
    void nodeIdIsStableForSamePort() {
        LivenessProbeNodeIdentity identity = new LivenessProbeNodeIdentity(18796);

        assertEquals(identity.nodeId(), identity.nodeId());
        assertEquals(identity.nodeId(), new LivenessProbeNodeIdentity(18796).nodeId());
    }

    /** 端口拿不到时（非 Web 环境）退化成不带端口，仍要是个可用标识，不能是空串。 */
    @Test
    @DisplayName("无端口时退化为主机标识")
    void missingPortFallsBackToHostOnly() {
        String nodeId = new LivenessProbeNodeIdentity(0).nodeId();

        assertTrue(nodeId != null && !nodeId.isBlank());
        assertTrue(!nodeId.endsWith(":0"), "端口缺失不应把 0 拼进标识: " + nodeId);
    }
}
