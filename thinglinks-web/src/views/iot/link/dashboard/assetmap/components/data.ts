interface GroupItem {
  title: string;
  icon: string;
  color: string;
  desc: string;
  date: string;
  group: string;
}

interface NavItem {
  title: string;
  icon: string;
  color: string;
}

interface DynamicInfoItem {
  avatar: string;
  name: string;
  date: string;
  desc: string;
}

export const navItems: NavItem[] = [
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '首页',
    icon: 'ion:home-outline',
    color: '#1fdaca',
  },
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '仪表盘',
    icon: 'ion:grid-outline',
    color: '#bf0c2c',
  },
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '组件',
    icon: 'ion:layers-outline',
    color: '#e18525',
  },
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '系统管理',
    icon: 'ion:settings-outline',
    color: '#3fb27f',
  },
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '权限管理',
    icon: 'ion:key-outline',
    color: '#4daf1bc9',
  },
  {
    // i18n-ignore: 未引用的模板示例数据
    title: '图表',
    icon: 'ion:bar-chart-outline',
    color: '#00d8ff',
  },
];

export const dynamicInfoItems: DynamicInfoItem[] = [
  {
    avatar: 'dynamic-avatar-1|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '威廉',
    // i18n-ignore: 未引用的模板示例数据
    date: '刚刚',
    // i18n-ignore: 未引用的模板示例数据
    desc: `在 <a>开源组</a> 创建了项目 <a>Vue</a>`,
  },
  {
    avatar: 'dynamic-avatar-2|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '艾文',
    // i18n-ignore: 未引用的模板示例数据
    date: '1个小时前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `关注了 <a>威廉</a> `,
  },
  {
    avatar: 'dynamic-avatar-3|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '克里斯',
    // i18n-ignore: 未引用的模板示例数据
    date: '1天前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `发布了 <a>个人动态</a> `,
  },
  {
    avatar: 'dynamic-avatar-4|svg',
    name: 'Vben',
    // i18n-ignore: 未引用的模板示例数据
    date: '2天前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `发表文章 <a>如何编写一个Vite插件</a> `,
  },
  {
    avatar: 'dynamic-avatar-5|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '皮特',
    // i18n-ignore: 未引用的模板示例数据
    date: '3天前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `回复了 <a>杰克</a> 的问题 <a>如何进行项目优化？</a>`,
  },
  {
    avatar: 'dynamic-avatar-6|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '杰克',
    // i18n-ignore: 未引用的模板示例数据
    date: '1周前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `关闭了问题 <a>如何运行项目</a> `,
  },
  {
    avatar: 'dynamic-avatar-1|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '威廉',
    // i18n-ignore: 未引用的模板示例数据
    date: '1周前',
    // i18n-ignore: 未引用的模板示例数据
    desc: `发布了 <a>个人动态</a> `,
  },
  {
    avatar: 'dynamic-avatar-1|svg',
    // i18n-ignore: 未引用的模板示例数据
    name: '威廉',
    date: '2021-04-01 20:00',
    // i18n-ignore: 未引用的模板示例数据
    desc: `推送了代码到 <a>Github</a>`,
  },
];

export const groupItems: GroupItem[] = [
  {
    title: 'Github',
    icon: 'carbon:logo-github',
    color: '',
    // i18n-ignore: 未引用的模板示例数据
    desc: '不要等待机会，而要创造机会。',
    // i18n-ignore: 未引用的模板示例数据
    group: '开源组',
    date: '2021-04-01',
  },
  {
    title: 'Vue',
    icon: 'ion:logo-vue',
    color: '#3fb27f',
    // i18n-ignore: 未引用的模板示例数据
    desc: '现在的你决定将来的你。',
    // i18n-ignore: 未引用的模板示例数据
    group: '算法组',
    date: '2021-04-01',
  },
  {
    title: 'Html5',
    icon: 'ion:logo-html5',
    color: '#e18525',
    // i18n-ignore: 未引用的模板示例数据
    desc: '没有什么才能比努力更重要。',
    // i18n-ignore: 未引用的模板示例数据
    group: '上班摸鱼',
    date: '2021-04-01',
  },
  {
    title: 'Angular',
    icon: 'ion:logo-angular',
    color: '#bf0c2c',
    // i18n-ignore: 未引用的模板示例数据
    desc: '热情和欲望可以突破一切难关。',
    group: 'UI',
    date: '2021-04-01',
  },
  {
    title: 'React',
    icon: 'bx:bxl-react',
    color: '#00d8ff',
    // i18n-ignore: 未引用的模板示例数据
    desc: '健康的身体是实现目标的基石。',
    // i18n-ignore: 未引用的模板示例数据
    group: '技术牛',
    date: '2021-04-01',
  },
  {
    title: 'Js',
    icon: 'ion:logo-javascript',
    color: '#EBD94E',
    // i18n-ignore: 未引用的模板示例数据
    desc: '路是走出来的，而不是空想出来的。',
    // i18n-ignore: 未引用的模板示例数据
    group: '架构组',
    date: '2021-04-01',
  },
];
