export default {
  table: { title: 'CA License Certificates' },
  id: 'ID',
  certName: 'Certificate Name',
  serialNumber: 'Serial Number',
  commonName: 'Common Name',
  organization: 'Organization',
  organizationalUnit: 'Organizational Unit',
  countryName: 'Country',
  provinceName: 'State/Province',
  localityName: 'City',
  email: 'Email',
  licenseBase64: 'License File (Base64)',
  businessLicenseFileid: 'Business License File ID',
  authorizationCertFileid: 'Authorization File ID',
  algorithm: 'Signature Algorithm',
  param1: 'RSA n / ECC x',
  param2: 'RSA e / ECC y',
  extendParams: 'Extended Info',
  notBefore: 'Issued At',
  notAfter: 'Expires At',
  revokeTime: 'Revoked At',
  expirationDate: 'Validity Period',
  state: 'Certificate Status',
  remark: 'Remarks',
  createdTime: 'Created At',
  createdBy: 'Created By',
  updatedTime: 'Updated At',
  updatedBy: 'Updated By',
  createdOrgId: 'Creator Organization',
  detailTitle: 'CA License Certificate Details',
  importTitle: 'Import CA Certificate',
  caCertPem: 'CA certificate PEM',
  thumbprint: 'Thumbprint (SHA-256)',
  remainingValidity: 'Remaining Validity',
  validityRemaining: '{days} days left',
  expired: 'Expired',
  boundDeviceCount: 'Bound Devices',
  onlineDeviceCount: 'Online',
  switchView: 'Switch view',
  contentTip: 'PEM content of this CA certificate, copy for client-side verification',

  card: {
    nameFallback: 'Unnamed certificate',
  },

  status: {
    pending: 'Pending',
    issued: 'Issued',
    revoked: 'Revoked',
    other: 'Unavailable',
  },

  placeholder: {
    certName: 'e.g. Aliyun IoT CA',
    caCertPem: 'Paste CA certificate PEM content, starting with -----BEGIN CERTIFICATE-----',
    remark: 'Optional notes (purpose, associated app, etc.)',
  },

  action: {
    issue: 'Issue',
    revoke: 'Revoke',
    downloadPack: 'Download Pack',
    testSsl: 'SSL Test',
    viewImpact: 'View Impact',
  },

  import: {
    tip:
      'Paste a standard PEM CA root certificate. The system will auto-extract cert name, ' +
      'serial number, validity period, signature algorithm, etc.',
    confirm: 'Import',
    success: 'Certificate imported successfully',
    failed: 'Failed to import certificate',
  },

  edit: {
    title: 'Edit Certificate Info',
    tip: 'PEM-derived fields (serial number, CN, algorithm, etc.) are read-only. You can only update the display name and remark.',
    success: 'Saved successfully',
    failed: 'Failed to save',
    noId: 'Select a certificate to edit',
    backList: 'Back to list',
  },

  detail: {
    refresh: 'Refresh',
    loadFailed: 'Failed to load certificate detail',
  },

  impact: {
    title: 'Revoke Impact',
    warning:
      'This will immediately affect {count} devices ({online} online). Affected devices will fail SSL authentication.',
    confirm: 'I understand, revoke now',
    boundDevices: 'Bound devices (top 50)',
    deviceIdentification: 'Device ID',
    deviceName: 'Device Name',
    online: 'Status',
    connectStatusOnline: 'Online',
    connectStatusOffline: 'Offline',
    revokeReason: 'Revoke reason',
    revokeReasonPh: 'Recommended for audit trail',
    revokeSuccess: 'Certificate revoked successfully',
    revokeFailed: 'Failed to revoke certificate',
    loadFailed: 'Failed to load impact data',
    top50Tip: 'Total {count} bound devices, showing first 50',
  },

  downloadPack: {
    tip: 'Issue a client certificate signed by this CA and download as a ZIP package',
    caInfo: 'Signed by',
    notAfter: 'Client certificate expiry',
    notAfterPh: 'Pick an expiry date (within 1 year recommended)',
    confirm: 'Issue & Download',
    success: 'Client pack download started',
    failed: 'Issue or download failed',
  },

  audit: {
    tabTitle: 'Audit Timeline',
    type: 'Action',
    detail: 'Details',
    operator: 'Operator',
    time: 'Time',
    empty: 'No audit records yet',
  },

  tabs: {
    basic: 'Basic',
    content: 'Content',
    devices: 'Devices',
    audit: 'Audit',
  },
  list: 'List',
};
