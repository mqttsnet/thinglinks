import { FormSchema } from '/@/components/Form';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();

export const formSchema: FormSchema[] = [
  {
    field: 'id',
    label: 'ID',
    component: 'Input',
    show: false,
  },
  {
    field: 'oldPassword',
    label: t('thinglinks.profile.password.current'),
    component: 'InputPassword',
    componentProps: {
      autocomplete: 'off',
      placeholder: t('thinglinks.profile.password.current'),
    },
  },
  {
    field: 'password',
    label: t('thinglinks.profile.password.new'),
    component: 'StrengthMeter',
    componentProps: {
      autocomplete: 'off',
      placeholder: t('thinglinks.profile.password.new'),
    },
  },
  {
    field: 'confirmPassword',
    label: t('thinglinks.profile.password.confirm'),
    component: 'InputPassword',
    componentProps: {
      autocomplete: 'off',
      placeholder: t('thinglinks.profile.password.confirm'),
    },
    dynamicRules: ({ values }) => {
      return [
        {
          required: true,
          validator: (_, value) => {
            if (!value) {
              return Promise.reject(t('thinglinks.profile.password.confirmRequired'));
            }
            if (value !== values.password) {
              return Promise.reject(t('thinglinks.profile.password.mismatch'));
            }
            return Promise.resolve();
          },
        },
      ];
    },
  },
];
