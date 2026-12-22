export default {
  title: 'SSL Certificate Test',
  subtitle:
    'Simulates mutual SSL authentication for a device and checks the certificate chain step by step',
  inputTitle: 'Test Input',
  clientId: 'Client ID',
  clientIdPh: 'Optional; finds the CA bound to the device',
  targetCa: 'Target CA',
  targetCaPh: 'Select an issued CA',
  targetCaHint: 'If left blank, the CA bound to the device is used',
  clientCert: 'Client Certificate',
  clientCertPh: 'Paste the certificate in PEM (BEGIN/END CERTIFICATE) or Base64 format',
  uploadFile: 'Upload',
  uploadHint: '.pem, .crt, .cer or .txt',
  startTest: 'Start Test',
  reset: 'Reset',
  needClientCert: 'Enter the client certificate',
  testException: 'Test failed. Try again later.',

  resultTitle: 'Verification Steps',
  emptyHint: 'Fill in the form on the left and click Start Test',
  testing: 'Testing...',
  testPass: 'Test passed',
  testFail: 'Test failed',
  totalCost: 'Total {ms} ms',

  step: {
    pass: 'Pass',
    fail: 'Fail',
    skip: 'Skipped',
  },
};
