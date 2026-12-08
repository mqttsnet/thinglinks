package com.mqttsnet.thinglinks.video.service.group;

/**
 * GB28181 目录树落库。
 *
 * <p>下级平台上报的目录天然是树：行政区划、业务分组、虚拟组织三类容器节点，摄像机挂在
 * 容器下面。{@code CatalogChannelParser} 已经把 {@code ParentID} / {@code BusinessGroupID}
 * 解析出来了，但只塞进 {@code video_channel.extend_params} 的 JSON，页面拿到的仍是一张
 * 平铺的通道表——几百上千个通道平铺等于没法用。</p>
 *
 * <p>本接口在目录同步收尾时把这棵树落进 {@code video_device_group} 与
 * {@code video_device_group_relation}，不新建表。写入范围严格限定在
 * {@code source_device_identification} 等于本设备的行：用户自建的分组一行都不碰。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public interface VideoCatalogGroupSyncService {

    /**
     * 按设备当前的通道快照重建它的目录树。
     *
     * <p>幂等：同一份目录反复同步得到同一棵树。全量 upsert，不做"删除重建"。
     * 目录里一个容器节点都没有（普通 IPC、小路数 NVR）时不建任何分组，并清掉该设备
     * 此前同步出来的分组——平铺的目录就让它保持平铺。</p>
     *
     * @param deviceIdentification 设备国标编号
     * @param deviceName           设备名称，用于命名设备根节点；为空时回落设备国标编号
     * @return 本次同步后该设备名下的分组行数（含设备根节点），0 表示目录是平的
     */
    int syncFromCatalog(String deviceIdentification, String deviceName);
}
