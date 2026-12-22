export default {
  table: { title: 'OTA Upgrade Packages' },
  detailTitle: 'OTA Resource Details',
  detailAsideTip: 'The package type determines how a device upgrades and verifies',
  group: {
    basic: 'Basic Info',
    product: 'Product & Target Version',
    package: 'Upgrade Package',
    extra: 'Description & Extras',
    timeline: 'Timeline',
  },
  id: 'ID',
  appId: 'Application',
  packageName: 'Package Name',
  packageType: 'Package Type',
  productIdentification: 'Product Identifier',
  version: 'Version',
  productVersionNo: 'Target Product Version',
  productVersionNoRequired: 'Select the target product version',
  upgradePackage: 'Upgrade Package',
  fileLocation: 'File Location',
  signMethod: 'Signature Method',
  status: 'Status',
  description: 'Description',
  customInfo: 'Custom Info',
  remark: 'Description',
  createdBy: 'Created By',
  createdTime: 'Created At',
  updatedBy: 'Updated By',
  updatedTime: 'Updated At',
  createdOrgId: 'Creator Organization',
  helpMessage: {
    version:
      'Enter the version (x.y.z[-prerelease][+build]), e.g. 1.0.0, 1.0.0-alpha, 1.0.0+20200101',
    customInfo:
      'Custom information has no restrictions on format or content and will be sent to the device ' +
      'in the upgrade notification after creating an upgrade task based on this upgrade package',
    productVersionNo:
      'After a device upgrades via this package, or reports the matching firmware / software version, its bound product ' +
      'version auto-switches to the shadow version chosen here. Publish a shadow version under the product first.',
  },
  versionRule: 'Invalid version format',
  placeholder: {
    customInfoPlaceholder: 'Enter custom information to push to the device',
    descriptionPlaceholder: 'Enter the package description',
  },
  codeEditorDefine: {
    title: 'Writing Helper',
    helpMessage: 'Helps you write custom parameters',
    placeholder: 'Enter custom parameters as JSON',
    description: 'Enter valid JSON',
  },
  triggerRule: {
    title: 'Select Product',
    description1: 'This product is already selected',
    description2: 'Select a product first',
  },
};
