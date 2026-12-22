import { FormSchema } from '/@/components/Form';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();

export const formSchema = (handleSendCode: Fn): FormSchema[] => {
  return [
    {
      field: 'mobile',
      label: t('thinglinks.profile.basic.mobile'),
      component: 'Input',
    },
    {
      field: 'templateCode',
      label: t('thinglinks.profile.basic.messageTemplate'),
      show: false,
      component: 'Input',
    },
    {
      field: 'code',
      label: t('sys.login.captcha'),
      component: 'InputCountDown',
      componentProps: {
        sendCodeApi: handleSendCode,
      },
    },
  ];
};
