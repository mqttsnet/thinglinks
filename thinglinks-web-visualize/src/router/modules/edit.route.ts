import { RouteRecordRaw } from 'vue-router'
import { EditEnum } from '@/enums/pageEnum'

// 引入路径
const importPath = {
  [EditEnum.CHART_EDIT_NAME]: () => import('@/views/edit/index.vue')
}

const chartRoutes: RouteRecordRaw = {
  path: EditEnum.CHART_EDIT,
  name: EditEnum.CHART_EDIT_NAME,
  component: importPath[EditEnum.CHART_EDIT_NAME],
  meta: {
    title: '编辑',  // i18n-ignore 路由标题在 router-guards 里翻译
    isRoot: true
  }
}


export default chartRoutes