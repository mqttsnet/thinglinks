import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();
// 列表页字段
export const columns = (): BasicColumn[] => {
  return [
    {
      title: t('devOperation.tenant.defUser.username'),
      dataIndex: 'username',
    },
    {
      title: t('devOperation.tenant.defUser.nickName'),
      dataIndex: 'nickName',
    },
    {
      title: t('thinglinks.common.createdTime'),
      dataIndex: 'sessionTime',
    },
    {
      title: t('devOperation.tenant.defUser.expireTime'),
      dataIndex: 'expireTime',
    },
    {
      title: t('devOperation.tenant.defUser.count'),
      width: 100,
      dataIndex: 'count',
      slots: { default: 'count' },
    },
  ];
};

export const searchFormSchema: FormSchema[] = [
  {
    field: 'nickName',
    label: t('devOperation.tenant.defUser.nickName'),
    component: 'Input',
  },
  {
    field: 'username',
    label: t('devOperation.tenant.defUser.username'),
    component: 'Input',
  },
];

export const tokenListColumns = (): BasicColumn[] => {
  return [
    {
      title: 'Token',
      dataIndex: 'tokenValue',
    },
    {
      title: t('devOperation.system.online.deviceType'),
      dataIndex: 'deviceType',
      width: 80,
    },
    {
      title: t('devOperation.system.online.createdAt'),
      dataIndex: 'sessionTime',
    },
    {
      title: t('devOperation.system.online.expiresAt'),
      dataIndex: 'expireTime',
    },
  ];
};
