export default {
  pageTitle: 'SIP 节点',
  listenPort: '监听端口',
  commandTimeout: '命令超时',
  nodeCount: '在线节点数',
  clusterNodes: '在线节点',
  readonlyHint:
    '摄像头的「SIP 服务器地址 / 端口」请填下方节点的接入地址；「SIP 服务器编号」「SIP 域」「认证密码」在「SIP 接入配置」中查看。本页为只读运行状态。',
  online: '在线',
  offline: '离线',
  accessAddress: '接入地址',
  accessAddressHelp:
    '摄像头「SIP 服务器地址 / 端口」填这个值。多个节点任选其一，填哪个设备就接入哪个节点。',
  accessAddressMissing:
    '该节点暂未指定对外地址，当前显示的是自动识别的网卡地址。若摄像头与平台不在同一网段可能无法接入，请联系运维确认。',
  notConfigured: '未配置',
  monitorNic: '监听网卡',
  monitorNicHelp:
    '该节点进程实际使用的网卡，供排查网络问题时参考。摄像头请使用上方的「接入地址」。',
  lastHeartbeat: '最后心跳',
  noNode: '当前无在线节点。若服务已启动，请检查 Redis 连接与心跳任务。',
};
