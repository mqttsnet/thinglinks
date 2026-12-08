package com.mqttsnet.thinglinks.common.cache;

/**
 * 用于同一管理和生成缓存的key， 避免多个项目使用的key重复
 * <p>
 * 使用@Cacheable时， 其value值一定要在此处指定
 *
 * @author mqttsnet
 * @date 2020/10/21
 */
public interface CacheKeyTable {

    /**
     * 验证码 前缀
     * 完整key: captcha:{key} -> str
     */
    String CAPTCHA = "captcha";
    /**
     * token 前缀
     * 完整key： token:{token} -> userid
     */
    String TOKEN = "token";


    //------------------

    // 权限系统缓存 start
    /**
     * 总 登录次数
     * total_login_pv:{TENANT} -> Long
     */
    String TOTAL_LOGIN_PV = "total_login_pv";
    /**
     * 今日 登录次数
     * today_login_pv:{TENANT}:{today} -> Long
     */
    String TODAY_LOGIN_PV = "today_login_pv";
    /**
     * 今日登录总ip
     * today_login_iv:{TENANT}:{today} -> int
     */
    String TODAY_LOGIN_IV = "today_login_iv";
    /**
     * 今日登录总ip
     * TOTAL_LOGIN_IV:{TENANT} -> int
     */
    String TOTAL_LOGIN_IV = "total_login_iv";
    /**
     * 今日 PV
     * today_pv:{TENANT} -> int
     */
    String TODAY_PV = "today_pv";
    /**
     * 总 PV
     * total_pv:{TENANT} -> int
     */
    String TOTAL_PV = "total_pv";
    /**
     * 最近10访问记录
     * login_log_tenday:{TENANT}:{today}:{account} -> Map
     */
    String LOGIN_LOG_TEN_DAY = "login_log_tenday";
    /**
     * 登录总次数
     * login_log_browser:{TENANT} -> Map
     */
    String LOGIN_LOG_BROWSER = "login_log_browser";
    /**
     * 登录总次数
     * login_log_system{TENANT} -> Map
     */
    String LOGIN_LOG_SYSTEM = "login_log_system";
    /**
     * 参数 前缀
     * 完整key: parameter_key:{key} -> obj
     */
    String PARAMETER_KEY = "parameter_key";
    /**
     * 在用用户 前缀
     * 完整key: online:{userid} -> token (String)
     */
    String ONLINE = "online";
    /**
     * 用户token 前缀
     * 完整key: token_user_id:{token} -> userid (Long)
     */
    String TOKEN_USER_ID = "token_user_id";
    /**
     * 用户注册 前缀
     * 完整key: register:{注册类型}:{手机号}
     */
    String REGISTER_USER = "register";

    interface System {

        /**
         * 租户
         */
        String TENANT = "def_tenant";
        /**
         * 状态正常的租户ID列表
         */
        String NORMAL_TENANT_ID = "normal_tenant_id";
        /**
         * 应用
         */
        String APPLICATION = "def_application";
        /**
         * 默认字典
         */
        String DICT = "def_dict";
        /**
         * 默认参数
         */
        String DEF_PARAMETER = "def_parameter";

        /**
         * 用户 前缀
         */
        String DEF_USER = "def_user";
        /**
         * 客户端
         */
        String DEF_CLIENT = "def_client";

        /**
         * 租户拥有的资源
         */
        String TENANT_APPLICATION_RESOURCE = "t_a_r";
        /**
         * 租户拥有的应用
         */
        String TENANT_APPLICATION = "t_a";

        /**
         * 资源
         */
        String RESOURCE = "dr";
        /**
         * 资源接口
         */
        String RESOURCE_API = "dra";
        String ALL_RESOURCE_API = "all_dra";

        /**
         * MCP 接入凭证还原出的身份快照
         */
        String MCP_CREDENTIAL = "def_mcp_credential";
    }


    /**
     * 消息服务缓存 start
     */
    interface Base {

        /**
         * 站内信 WebSocket 集群路由 前缀
         * <p>
         * 业务类型按「ws.业务」命名，使同一服务下的多个 ws 端点互相隔离。
         * 完整key:
         * lc:base:ws.msg:node:string:{principal} -> Set&lt;nodeId&gt;  该用户当前连在哪些节点
         * lc:base:ws.msg:stream:{nodeId}      -> Stream           投递给指定节点的推送消息
         */
        String WS_MSG = "ws.msg";

        /**
         * 租户自定义字典
         */
        String BASE_DICT = "base_dict";
        /**
         * 组织 前缀
         */
        String BASE_ORG = "base_org";
        /**
         * 岗位 前缀
         */
        String BASE_POSITION = "base_position";
        /**
         * 员工 前缀
         */
        String BASE_EMPLOYEE = "base_employee";
        /**
         * 全局员工 前缀
         */
        String DEF_USER_TENANT = "def_user_tenant";

        /**
         * 角色 前缀
         * 完整key: role:{roleId}
         */
        String ROLE = "role";
        /**
         * 角色拥有那些资源 前缀
         * 完整key: role_resource:{ROLE_ID} -> [RESOURCE_ID, ...]
         */
        String ROLE_RESOURCE = "role_resource";
        /**
         * 员工拥有那些角色 前缀
         * 完整key: employee_role:{EMPLOYEE_ID} -> [ROLE_ID, ...]
         */
        String EMPLOYEE_ROLE = "employee_role";

        /**
         * 角色拥有那些组织 前缀
         * 完整key: employee_org:{EMPLOYEE_ID} -> [ORG_ID, ...]
         */
        String EMPLOYEE_ORG = "employee_org";

        /**
         * 角色拥有那些组织 前缀
         * 完整key: org_role:{ORG_ID} -> [ROLE_ID, ...]
         */
        String ORG_ROLE = "org_role";
    }
    // 消息服务缓存 end

    // Mqs物联网业务系统缓存 start
    interface Mqs {


        /**
         * WS 协议 Session 前缀
         */
        String PROTOCOL_WS_SESSION = "def_protocol_ws_session";

        /**
         * 协议总线指标计数器(集群级)。
         * <p>Hash 桶按 (tenantId, date, dimension) 维度,field 按 label 组合,value 累计计数。
         * <p>完整 key: mqs:{tenantId}:bus_stats_counter:bucket:obj:{date}:{dimension}
         */
        String BUS_STATS_COUNTER = "bus_stats_counter";

        /**
         * 协议总线时延 ZSet(P99 计算 / 滚动窗口分位查询)。
         * <p>完整 key: mqs:{tenantId}:bus_stats_latency:zset:obj:{date}:{stage}
         */
        String BUS_STATS_LATENCY = "bus_stats_latency";

        /**
         * 设备心跳补偿节流标记(同设备 60s 内最多一次 status 修正写).
         * <p>{@code DeviceHeartbeatStage} 用:PING 通过 ttl ≤ 0 判断未节流时,
         * SET 节流 key + 调 facade 强制把 status 写为 ONLINE(无 hlc,不污染 lifecycle stream),
         * 自愈 link 偶发写失败或被节流误判导致的 OFFLINE 假象.
         * <p>完整 key: mqs:{tenantId}:heartbeat_reconcile:id:string:{clientId}
         */
        String HEARTBEAT_RECONCILE = "heartbeat_reconcile";

    }

    // Mqs物联网业务系统缓存 end

    // Broker 协议接入层缓存 start
    interface Broker {

        /**
         * WS 下行命令的集群路由 前缀
         * <p>注册表记录设备 ws 连接在哪个 broker 节点，下行命令据此定向投递，
         * 而不是 Kafka 全量广播后由各节点自行过滤。
         */
        String WS_COMMAND_DOWNLINK = "ws.command.downlink";

        /**
         * WS 设备 session 全量信息:clientId → 设备连接渠道信息(JSON)。
         * <p>存设备整条会话的渠道信息(clientId / 租户 / 设备&产品标识 / 协议 / 接入节点 /
         * channelId / 接入时间 / 最近活跃时间),供<b>多节点共享读取</b>:任一 broker / 业务节点
         * 都能据此判断设备是否在线、连在哪个节点、走什么渠道。
         * <p><b>不用于下行路由</b> —— 下行命令走 Kafka 广播语义 topic(各节点查本地 session 投递),
         * 不再依赖此 key 里的节点地址做点对点转发(节点地址仅作诊断展示)。
         * <p>TTL = 心跳超时(默认 90s);broker @OnOpen 写入,@OnClose 清除,心跳续期。
         */
        String WS_SESSION = "def_ws_session";

    }

    // Broker 协议接入层缓存 end

    // Link物联网业务系统缓存 start
    interface Link {

        /**
         * 全局设备档案 前缀
         */
        String DEVICE = "def_device";

        /**
         * 全局设备ACL规则 前缀
         */
        String DEVICE_ACL_RULE = "def_device_acl_rule";

        /**
         * 全局产品信息 前缀
         */
        String PRODUCT = "def_product";

        /**
         * 全局产品模型 前缀
         */
        String PRODUCT_MODEL = "def_product_model";

        /**
         * 全局产品模型超级表 前缀
         */
        String PRODUCT_MODEL_SUPER_TABLE = "def_product_model_super_table";


        /**
         * 全局设备数据收集池 前缀
         */
        String DEVICE_DATA_COLLECTION_POOL = "def_device_data_collection_pool";

        /**
         * 全局设备动作收集池 前缀
         */
        String DEVICE_ACTION_COLLECTION_POOL = "def_device_action_collection_pool";


        /**
         * 全局设备上行原始数据收集池 前缀
         */
        String ASCENDING_DEVICE_ORIGINAL_DATA_COLLECTION_POOL = "def_ascending_device_original_data_collection_pool";

        /**
         * 全局设备下行原始数据收集池 前缀
         */
        String DESCENDING_DEVICE_ORIGINAL_DATA_COLLECTION_POOL = "def_descending_device_original_data_collection_pool";


        /**
         * 全局上行数据计数器 前缀
         */
        String UP_LINK_DATA_COUNTER = "def_up_link_data_counter";

        /**
         * 全局下行数据计数器 前缀
         */
        String DOWN_LINK_DATA_COUNTER = "def_down_link_data_counter";


        /**
         * OTA升级任务执行器偏移量 前缀
         */
        String OTA_UPGRADE_TASK_EXECUTOR_OFFSET = "def_ota_upgrade_task_executor_offset";

        /**
         * OTA升级记录 前缀
         */
        String OTA_UPGRADE_RECORDS = "def_ota_upgrade_records";

        /**
         * 设备影子 WebSocket 集群路由 前缀
         * <p>用于 ws 节点注册表与 Stream 投递键，形如 link:ws.device.shadow:...
         */
        String WS_DEVICE_SHADOW = "ws.device.shadow";
    }
    // Link物联网业务系统缓存 end

    // Rule 规则服务缓存 start
    interface Rule {

        /**
         * 默认插件信息  前缀
         */
        String DEF_PLUGIN_INFO = "def_plugin_info";


        /**
         * 默认规则脚本  前缀
         */
        String DEF_GROOVY_SCRIPT = "def_groovy_script";

        /**
         * 规则脚本执行统计  前缀(按脚本唯一键聚 HASH:total/success/fail)
         */
        String GROOVY_SCRIPT_EXEC_STAT = "groovy_script_exec_stat";

        /**
         * 桥接规则(启用列表) 前缀
         * <p>完整 key 形如: rule:data_bridge_rule:app.dir:obj:{tenantId}:{appId}:{direction} -> List&lt;DataBridge&gt;
         * <p>BridgeRuleCache 走 CachePlusOps(Redis),事件驱动 del 失效。
         */
        String DATA_BRIDGE_RULE = "data_bridge_rule";

        /**
         * 数据桥接-数据源 前缀
         * <p>完整 key 形如: rule:data_source:id:obj:{tenantId}:{dataSourceId} -> DataSource
         * <p>SinkDispatcher 热路径取数据源时走此 key;DataSourceService update/delete 时主动 del。
         */
        String DATA_SOURCE = "data_source";

        /**
         * 规则执行日志时间窗统计 前缀
         * <p>完整 key 形如: rule:{tenantId}:rule_execution_log_stats:query:obj:{查询条件摘要} -> 统计结果
         * <p>该统计对 rule_execution_log 做全表聚合，百万行量级单次 2 秒起，并发时会占满连接池
         * 把同服务的其它查询一起拖超时。短 TTL 自然过期，不做事件失效——统计本身不要求实时。
         */
        String RULE_EXECUTION_LOG_STATS = "rule_execution_log_stats";

        /** 规则事件触发索引桶 */
        String RULE_TRIGGER_INDEX = "rule_trigger_index";

        /** 事件触发规则详情缓存 */
        String RULE_TRIGGER_DETAILS = "rule_trigger_details";

        /** 设备最新物模型快照 */
        String RULE_LATEST_SNAPSHOT = "rule_latest_snapshot";

        /** 规则事件防抖计数与首值快照 */
        String RULE_ANTI_SHAKE = "rule_anti_shake";

        /** 规则动作执行冷却闸 */
        String RULE_ACTION_COOLDOWN = "rule_action_cooldown";

        /** 条件上一次的评估结果，用于边沿触发（只在"不成立→成立"那一次放行） */
        String RULE_CONDITION_EDGE = "rule_condition_edge";

        /** 条件组连续成立的起始时刻，用于"持续 N 秒"判定 */
        String RULE_CONDITION_DURATION = "rule_condition_duration";

        /** 条件成立时开出的告警记录，用于条件恢复时自动结单 */
        String RULE_ALARM_OPEN_RECORD = "rule_alarm_open_record";

    }
    // Rule规则服务缓存 end

    // Card物联卡业务系统缓存 start
    interface Card {

        /**
         * 移动 One Link平台 tokenKey  前缀
         */
        String DEF_CHANNEL_ONE_LINK_TOKEN_KEY = "def_channel_one_link_token_key";

    }
    // Card物联卡业务系统缓存 end


    // Video视频流系统缓存 start
    interface Video {

        /**
         * 设备状态推送 WebSocket 集群路由 前缀
         * <p>租户级广播频道，principal 固定为 {@code broadcast}，
         * 该租户在某节点上的所有观察连接共用一条路由。
         */
        String WS_DEVICE_STATUS = "ws.device.status";

        /**
         * 告警推送 WebSocket 集群路由 前缀（租户级广播，同上）
         */
        String WS_ALARM = "ws.alarm";

        /**
         * 全局流媒体服务器 前缀
         */
        String MEDIA_SERVER = "def_media_server";

        /**
         * ZLM Hook 派生凭据（全局持久 Hash，field=mediaIdentification）
         */
        String MEDIA_SERVER_HOOK_CREDENTIAL = "def_media_server_hook_credential";


        /**
         * 全局设备信息 前缀
         */
        String DEVICE_INFO = "def_device_info";

        /**
         * 全局设备通道信息 前缀
         */
        String DEVICE_CHANNEL = "def_device_channel";


        /**
         * 全局 SIP Session Call信息 前缀
         */
        String SIP_SESSION_CALL = "def_sip_session_call";


        /**
         * 主动拉流设备存活探测的连续失败计数 前缀
         */
        String LIVENESS_FAILURE = "def_liveness_failure";


        /**
         * 主动拉流设备存活探测的副本节点注册表 前缀
         */
        String LIVENESS_PROBE_NODE = "def_liveness_probe_node";

        /**
         * SSRC 池 前缀（Hash：已用/可用集合）
         */
        String SSRC_POOL = "def_ssrc_pool";

        /**
         * SSRC 池空闲索引 前缀（Set：按前缀分表的可用 SSRC）
         * <p>
         * 它是 {@link #SSRC_POOL} 的加速索引而不是权威数据：权威状态始终在 SSRC_POOL 这把 Hash 里。
         * 索引缺失或落后时分配会退回全量扫描，因此**不需要数据迁移**，也允许对账任务随时重建。
         */
        String SSRC_POOL_FREE_INDEX = "def_ssrc_pool_free";

        /**
         * 出站 SSRC 租约池前缀（与接收 SSRC 池隔离）
         */
        String OUTBOUND_SSRC_POOL = "def_outbound_ssrc_pool";

        /**
         * 出站 SSRC 池空闲索引 前缀（ZSet：分值为变为可用的时刻）
         * <p>
         * 与 {@link #SSRC_POOL_FREE_INDEX} 同理，是加速索引不是权威数据；缺失时领取退回全量扫描。
         * 用 ZSet 而不是 Set，是为了让 ZPOPMIN 取到"最久未使用"的那个——刚释放的 SSRC 立刻复用，
         * 上一路会话的滞留 RTP 可能串进新会话。
         */
        String OUTBOUND_SSRC_POOL_FREE_INDEX = "def_outbound_ssrc_pool_free";

        /** 出站 SSRC 权威租约池（Hash，按租户/媒体节点/domain suffix 隔离）。 */
        String OUTBOUND_SSRC_LEASE_POOL = "def_outbound_ssrc_lease_pool";

        /** 出站 SSRC 空闲加速索引（Set，命中后仍须复核权威 Hash）。 */
        String OUTBOUND_SSRC_FREE_SET = "def_outbound_ssrc_free_set";

        /** 每个租户/媒体节点已经初始化过的四位 domain suffix 集合。 */
        String OUTBOUND_SSRC_SUFFIX_REGISTRY = "def_outbound_ssrc_suffix_registry";

        /**
         * SSRC 事务 前缀（关联设备/通道/流）
         */
        String SSRC_TRANSACTION = "def_ssrc_transaction";

        /**
         * 流信息 前缀（多协议 URL 缓存）
         */
        String STREAM_INFO = "def_stream_info";

        /**
         * RTP 端口池 前缀
         */
        String RTP_PORT_POOL = "def_rtp_port_pool";

        /**
         * 出站 RTP 推流会话前缀（每租户一个 Hash，field=媒体节点+SSRC）
         */
        String SEND_RTP_SESSION = "def_send_rtp_session";

        /**
         * 出站 RTP 发送端口池前缀（与接收 RTP 端口池隔离）
         */
        String SEND_RTP_PORT_POOL = "def_send_rtp_port_pool";

        /** 出站 RTP 发送端口权威租约池（Hash）。 */
        String SEND_RTP_PORT_LEASE_POOL = "def_send_rtp_port_lease_pool";

        /** 出站 RTP 发送端口空闲加速索引（Set）。 */
        String SEND_RTP_PORT_FREE_SET = "def_send_rtp_port_free_set";

        /** 上级录像查询映射的租户级持久下游 SN 序列。 */
        String CASCADE_RECORD_QUERY_SEQUENCE = "def_cascade_record_query_sequence";

        /** 上级录像查询单轮持久 Hash，key=(tenant, downstreamDeviceId, downstreamSn)。 */
        String CASCADE_RECORD_QUERY = "def_cascade_record_query";

        /** 可能拥有级联录像查询的全局租户注册表。 */
        String CASCADE_RECORD_QUERY_TENANTS = "def_cascade_record_query_tenants";

        /** 每租户级联录像查询 active generation 注册表。 */
        String CASCADE_RECORD_QUERY_ACTIVE = "def_cascade_record_query_active";

        /**
         * SIP 服务信息 前缀（集群实例注册）
         */
        String SIP_SERVER_INFO = "def_sip_server_info";

        /**
         * 租户 SIP 配置 前缀（全局 Hash，field=sipId）
         */
        String SIP_TENANT_CONFIG = "def_sip_tenant_config";

        /**
         * SIP 事务订阅 前缀（租户维度，等待设备 SIP 响应）
         */
        String SIP_SUBSCRIBE = "def_sip_subscribe";

        /**
         * MESSAGE 消息订阅 前缀（租户维度，等待设备消息应答）
         */
        String MSG_SUBSCRIBE = "def_msg_subscribe";

        /**
         * Hook 订阅 前缀（租户维度，ZLM Hook 回调匹配）
         */
        String HOOK_SUBSCRIBE = "def_hook_subscribe";

        /**
         * 异步请求结果 前缀（租户维度，前端等待 SIP 异步结果）
         */
        String DEFERRED_RESULT = "def_deferred_result";

        /**
         * 流恢复重试 前缀（租户维度，断流自动恢复计数）
         */
        String STREAM_RECOVERY = "def_stream_recovery";

        /**
         * 拉流代理播放授权 前缀（租户维度，记录平台起过哪些代理流）
         *
         * <p>国标推流靠 SSRC 池判定「这路流是平台要的」，而 RTSP/ONVIF 是平台让 ZLM 主动去拉，
         * 全程没有 SSRC，需要另一份登记表，否则 on_play 无从判断。
         */
        String PROXY_STREAM_AUTH = "def_proxy_stream_auth";

        /**
         * 设备端录像下发状态 前缀（租户维度，记录录像计划已经让设备开始录像）
         */
        String RECORD_DEVICE_STATE = "def_record_device_state";

        /**
         * 平台级联注册 legacy 前缀（全局混合 Hash，owner/runtime 拆分前的历史键，仅供迁移读取）。
         */
        String PLATFORM_REGISTER = "def_platform_register";

        /**
         * 平台级联注册 owner 前缀（全局持久 Hash，field=platformId）。
         */
        String PLATFORM_REGISTER_OWNER = "def_platform_register_owner";

        /**
         * 平台级联 REGISTER 运行状态前缀（全局短期 Hash，field=platformId）。
         */
        String PLATFORM_REGISTER_RUNTIME = "def_platform_register_runtime";

        /**
         * 平台订阅 前缀（租户维度，上级平台 Catalog/Position 订阅）
         */
        String SUBSCRIBE_HOLDER = "def_subscribe_holder";

        /**
         * JT1078 连接 前缀（租户维度，车载终端连接池）
         */
        String JT1078_CONN = "def_jt1078_conn";

        /**
         * JT1078 终端手机号 → 租户 全局索引 前缀（全局 Hash，field=simNumber）
         *
         * <p>车载终端上行只带一个手机号，平台必须先知道这个号属于哪个租户才能切到对应的库去查设备，
         * 否则第一条注册消息就会因为库名缺租户段而失败。与国标的 {@link #SIP_TENANT_CONFIG}
         * 同为「入站路由表」，区别只在国标按 sipId 查、这里按手机号查。
         */
        String JT1078_TENANT_INDEX = "def_jt1078_tenant_index";

        /**
         * JT1078 对讲下行接收端点 前缀（租户维度 Hash，field=对讲会话号）
         *
         * <p>记「哪个副本、在哪个端口等坐席音频」。不塞进国标的对讲会话是因为那里的
         * localRtpHost/localRtpPort 属于 SIP dialog 绑定的资源，要凑齐一整套 dialog 字段才写得进去，
         * 1078 没有 dialog，硬凑等于编造。放在这里也更干净：国标那套会话模型一个字节都不用动。
         */
        String JT1078_TALK_ENDPOINT = "def_jt1078_talk_endpoint";

        /**
         * 语音对讲通道占位标量键（value=sessionId）
         */
        String AUDIO_BROADCAST_CHANNEL = "def_audio_broadcast_channel";

        /**
         * 语音对讲设备级占位标量键（value=sessionId，同一设备仅允许一个会话）。
         */
        String AUDIO_BROADCAST_DEVICE = "def_audio_broadcast_device";

        /**
         * 语音对讲会话标量键（value=AudioBroadcastSession）
         */
        String AUDIO_BROADCAST_SESSION = "def_audio_broadcast_session";

        /**
         * 语音对讲一次性发布凭据状态标量键（只含 verifier/attempt/deadline，不含 bearer）
         */
        String AUDIO_BROADCAST_PUBLISH_TOKEN = "def_audio_broadcast_publish_token";

        /**
         * 语音对讲 SIP Play Call-ID 反向索引（value=sessionId）。
         */
        String AUDIO_BROADCAST_PLAY = "def_audio_broadcast_play";

        /**
         * 语音对讲 Broadcast Notify 等待期反向索引（value=sessionId）。
         */
        String AUDIO_BROADCAST_NOTIFY = "def_audio_broadcast_notify";

        /**
         * 语音对讲设备 INVITE Call-ID 反向索引（value=sessionId）。
         */
        String AUDIO_BROADCAST_CALL = "def_audio_broadcast_call";

        /**
         * 语音对讲媒体发送资源反向索引（mediaIdentification+ssrc -> sessionId）。
         */
        String AUDIO_BROADCAST_SENDER = "def_audio_broadcast_sender";

        /**
         * 语音对讲租户级持久 Broadcast SN 序列；Redis INCR 且永不设置 TTL。
         */
        String AUDIO_BROADCAST_SEQUENCE = "def_audio_broadcast_sequence";

        /**
         * 语音对讲全局 append-only 租户恢复注册表 Hash。
         */
        String AUDIO_BROADCAST_TENANTS = "def_audio_broadcast_tenants";

        /**
         * 语音对讲租户级持久恢复快照 Hash（field=sessionId）。
         */
        String AUDIO_BROADCAST_RECOVERY = "def_audio_broadcast_recovery";

        /**
         * 语音对讲租户级恢复到期索引 ZSet（member=sessionId）。
         */
        String AUDIO_BROADCAST_DUE = "def_audio_broadcast_due";

        /**
         * Catalog 当前轮次元数据标量键
         */
        String CATALOG_SYNC_METADATA = "def_catalog_sync_metadata";

        /**
         * Catalog 按设备与 SN 分桶的通道 Hash
         */
        String CATALOG_SYNC_CHANNELS = "def_catalog_sync_channels";

        /**
         * Catalog 单次收尾选举标量键
         */
        String CATALOG_SYNC_FINISH = "def_catalog_sync_finish";

        /**
         * Catalog 租户级持久轮次序列；通过 Redis INCR 使用且不设置生命周期。
         */
        String CATALOG_SYNC_SEQUENCE = "def_catalog_sync_sequence";

        /**
         * Catalog 租户与设备级的 token 租约。
         */
        String CATALOG_SYNC_GUARD = "def_catalog_sync_guard";

        /**
         * 平台发往设备的 SIP SUBSCRIBE dialog 标量键。
         */
        String DEVICE_SUBSCRIBE_DIALOG = "def_device_subscribe_dialog";

    }
    // Video视频流系统缓存 end
}
