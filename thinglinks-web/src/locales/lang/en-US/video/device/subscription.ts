export default {
  table: { title: 'Alarm Notification Subscriptions' },
  pageTitle: 'Alarm Subscription',

  subscriptionName: 'Subscription Name',
  channelType: 'Channel Type',
  messageTemplate: 'Message Template',
  eventType: 'Event Type',
  eventTypes: 'Event Types',
  priorityFilter: 'Priority Filter',
  priorityFilterAll: 'All',
  receiverScope: 'Receiver Scope',
  atAll: "{'@'}All",
  status: 'Status',
  createdTime: 'Created At',

  event: {
    ALARM: 'Alarm',
    DEVICE_ONLINE: 'Device Online',
    DEVICE_OFFLINE: 'Device Offline',
    STREAM_CLOSE: 'Stream Closed',
  },

  scope: {
    SELF: 'Creator',
    ORG: "Creator's Org",
    CUSTOM: 'Custom',
  },

  yes: 'Yes',
  no: 'No',
  enabled: 'Enabled',
  disabled: 'Disabled',

  editTitleAdd: 'Add Subscription',
  editTitleEdit: 'Edit Subscription',

  messageTemplateCode: 'Template Code',
  messageTemplateCodeHelp: 'Referenced from base ExtendMsgTemplate.code',
  priorityFilterHelp: 'Comma-separated, e.g. 1,2,3,4 (empty = all)',
  recipientIds: 'Recipient IDs',
  recipientIdsHelp: 'User IDs, comma-separated (within your dept only)',
  atAllLabel: "{'@'}All",
  jumpUrlTemplate: 'Jump URL Template',
  jumpUrlTemplateHelp: 'Supports variables: [sys.domain], [bizId] etc.',
  msgTemplate: 'Message Template',
  msgTemplatePlaceholder: 'Supports [var] placeholders, Markdown for DingTalk/WeChat',
  msgTemplateHelp: 'Leave empty to use base template default content',
  remark: 'Remarks',

  rule: {
    subscriptionName: 'Enter the subscription name',
    channelType: 'Select a channel type',
    templateCode: 'Enter the template code',
    eventTypes: 'Select event types',
    token: 'Enter the token',
    secret: 'Enter the secret',
    appId: 'Enter the AppId',
    appSecret: 'Enter the AppSecret',
  },
};
