export default {
  table: {
    title: 'ISV秘钥管理リスト',
  },
  id: 'id',
  isvId: 'ISV',
  keyFormat: '秘钥格式',
  publicKeyIsv: '開発者生成的公钥',
  privateKeyIsv: '開発者生成的私钥',
  publicKeyPlatform: '平台生成的公钥',
  privateKeyPlatform: '平台生成的私钥',
  createdTime: '追加时间',
  updatedTime: '更新時間',
  createdBy: '作成者id',
  updatedBy: '更新者id',
  resetIsvKeys: 'リセット開発者秘钥',
  restPlatformKeys: 'リセット平台秘钥',
  pkcs8: 'PKCS8（Java向け）',
  pkcs1: 'PKCS1（Java以外）',
  fileNameTag: '鍵',
  downloadTemplate:
    '\n以下の値は厳重に管理し、漏洩しないようにしてください。\n\nAppId:\n{appId}\n\n開発者の秘密鍵（署名の生成に使用）:\n{privateKeyIsv}\n\nプラットフォームの公開鍵（署名の検証に使用）:\n{publicKeyPlatform}\n\n',
};
