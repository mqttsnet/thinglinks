export default {
  table: { title: 'Device Groups' },
  id: 'ID',
  parentId: 'Parent ID',
  sortValue: 'Sort Order',
  appId: 'Application ID',
  groupName: 'Group Name',
  type: 'Group Type',
  typeOptions: {
    normalGroup: 'Normal Group',
  },
  state: 'Status',
  description: 'Description',
  remark: 'Remarks',
  createdTime: 'Created At',
  createdBy: 'Created By',
  updatedTime: 'Updated At',
  updatedBy: 'Updated By',
  createdOrgId: 'Creator Organization',
  delChildNodeTip:
    'The selected node and its child nodes will be permanently deleted. Delete them?',
  editDeviceGroup: {
    rootNode: 'Root Node',
    parentNode: 'Parent Node',
  },
  deviceGroupDetail: {
    groupDevice: 'Group Details',
    queryFail: 'Failed to load the group. Try again.',
    linkDevice: 'Linked Devices',
    groupId: 'Group ID',
    sortValueNum: 'Sort Order',
  },
  addDeviceToGroup: {
    title: 'Add Device to Group',
    addSuccess: 'Added',
  },
  search: {
    devicePlaceholder: 'Enter the device identifier',
  },
  treeLoadFailed: 'Failed to load the tree. Refresh the page.',
};
