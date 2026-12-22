import { query } from '/@/api/devOperation/application/defApplication';
import { tree } from '/@/api/devOperation/application/defResource';
import type { DefApplicationPageQuery } from '/@/api/devOperation/application/model/defApplicationModel';
import type { DefResourcePageQuery } from '/@/api/devOperation/application/model/defResourceModel';
import { useI18n } from '/@/hooks/web/useI18n';

/**
 * 查询应用，名称按当前语言显示。
 *
 * 内置应用的名称在 menu.ts 里有翻译，其他应用显示原名。只用于下拉选项等展示，提交时仍使用应用 ID。
 */
export async function queryApplicationOptions(params?: DefApplicationPageQuery) {
  const { t } = useI18n();
  const list = await query(params);
  return list.map((item) => ({ ...item, name: t(item.name || '') }));
}

/**
 * 查询应用的菜单树，名称按当前语言显示。只用于选择上级菜单等展示。
 */
export async function queryResourceTreeOptions(params?: DefResourcePageQuery) {
  const { t } = useI18n();
  const translate = (list: Recordable[] = []): Recordable[] =>
    list.map((item) => ({
      ...item,
      name: t(item.name),
      children: item.children?.length ? translate(item.children) : item.children,
    }));
  return translate((await tree(params)) as unknown as Recordable[]);
}
