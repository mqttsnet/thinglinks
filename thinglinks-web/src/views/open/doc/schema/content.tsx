import { ref } from 'vue';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();

export const commonParams = ref([
  {
    name: 'app_id',
    type: 'String',
    maxLength: 32,
    required: 1,
    description: t('basic.open.openDoc.appId'),
    example: '2014072300007148',
  },
  {
    name: 'method',
    type: 'String',
    maxLength: 128,
    required: 1,
    description: t('basic.open.openDoc.apiName'),
    example: 'shop.order.create',
  },
  {
    name: 'format',
    type: 'String',
    maxLength: 40,
    required: 0,
    description: t('basic.open.openDoc.formatDesc'),
    example: 'JSON',
  },
  {
    name: 'charset',
    type: 'String',
    maxLength: 10,
    required: 1,
    description: t('basic.open.openDoc.charsetDesc'),
    example: 'utf8',
  },
  {
    name: 'sign_type',
    type: 'String',
    maxLength: 10,
    required: 1,
    description: t('basic.open.openDoc.signTypeDesc'),
    example: 'RSA2',
  },
  {
    name: 'sign',
    type: 'String',
    maxLength: 344,
    required: 1,
    description: t('basic.open.openDoc.signDesc'),
    example: '',
  },
  {
    name: 'timestamp',
    type: 'String',
    maxLength: 19,
    required: 1,
    description: t('basic.open.openDoc.timestampDesc'),
    example: '2014-07-24 03:07:50',
  },
  {
    name: 'version',
    type: 'String',
    maxLength: 3,
    required: 1,
    description: t('basic.open.openDoc.versionDesc'),
    example: '1.0',
  },
  {
    name: 'app_auth_token',
    type: 'String',
    maxLength: 40,
    required: 0,
    description: t('basic.open.openDoc.appAuthTokenDesc'),
    example: 'xxxx',
  },
  {
    name: 'biz_content',
    type: 'String',
    maxLength: t('basic.open.openDoc.unlimited'),
    required: 1,
    description: t('basic.open.openDoc.bizContentDesc'),
    example: '',
  },
]);

export const resultData = ref([
  {
    name: 'code',
    type: 'String',
    description: t('basic.open.openDoc.gatewayCode'),
    example: `40004`,
  },
  {
    name: 'msg',
    type: 'String',
    description: t('basic.open.openDoc.gatewayMsg'),
    example: `Business Failed`,
  },
  {
    name: 'sub_code',
    type: 'String',
    description: t('basic.open.openDoc.bizCodeDesc'),
    example: `isv.invalid-parameter`,
  },
  {
    name: 'sub_msg',
    type: 'String',
    description: t('basic.open.openDoc.bizMsgDesc'),
    example: t('basic.open.openDoc.invalidParameter'),
  },
  {
    name: 'data',
    type: 'Object',
    description: t('basic.open.openDoc.dataDesc'),
    example: '',
  },
]);
