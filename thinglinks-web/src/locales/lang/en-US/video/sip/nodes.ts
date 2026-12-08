export default {
  pageTitle: 'SIP Nodes',
  listenPort: 'Listen Port',
  commandTimeout: 'Command Timeout',
  nodeCount: 'Online Nodes',
  clusterNodes: 'Online Nodes',
  readonlyHint:
    'Fill the SIP Server Address and Port on your cameras with a node’s access address below. The SIP server ID, SIP domain and auth password are in SIP Access Configuration. This page is read-only.',
  online: 'Online',
  offline: 'Offline',
  accessAddress: 'Access Address',
  accessAddressHelp:
    'The value to fill into a camera’s SIP Server Address and Port. With several nodes, pick any one — the camera connects to whichever node you choose.',
  accessAddressMissing:
    'No public address set for this node yet; the address shown is auto-detected from its network interface. Cameras on a different subnet may fail to connect — please check with your operations team.',
  notConfigured: 'Not configured',
  monitorNic: 'Listening NIC',
  monitorNicHelp:
    'Interfaces this node actually binds to, for network troubleshooting. Cameras should use the Access Address above.',
  lastHeartbeat: 'Last Heartbeat',
  noNode: 'No online nodes. If the service is running, check the Redis connection and the heartbeat task.',
};
