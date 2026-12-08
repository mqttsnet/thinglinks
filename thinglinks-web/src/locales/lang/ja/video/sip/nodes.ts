export default {
  pageTitle: 'SIP ノード',
  listenPort: 'リッスンポート',
  commandTimeout: 'コマンドタイムアウト',
  nodeCount: 'オンラインノード数',
  clusterNodes: 'オンラインノード',
  readonlyHint:
    'カメラの「SIP サーバアドレス / ポート」には、下のノードの接続アドレスを入力してください。「SIP サーバ番号」「SIP ドメイン」「認証パスワード」は「SIP 接続設定」で確認できます。本ページは参照専用です。',
  online: 'オンライン',
  offline: 'オフライン',
  accessAddress: '接続アドレス',
  accessAddressHelp:
    'カメラの「SIP サーバアドレス / ポート」に入力する値です。ノードが複数ある場合はいずれか一つを選び、そのノードに接続されます。',
  accessAddressMissing:
    'このノードは公開アドレスが未指定のため、自動検出した NIC アドレスを表示しています。カメラとネットワークが異なる場合は接続できないことがあります。運用担当にご確認ください。',
  notConfigured: '未設定',
  monitorNic: 'リッスン NIC',
  monitorNicHelp:
    'このノードが実際にバインドしている NIC。ネットワーク調査用です。カメラには上の「接続アドレス」を使用してください。',
  lastHeartbeat: '最終ハートビート',
  noNode: 'オンラインノードがありません。サービス起動済みの場合は Redis 接続とハートビートタスクを確認してください。',
};
