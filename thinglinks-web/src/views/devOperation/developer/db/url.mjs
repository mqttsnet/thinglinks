/** 从 Vite 代理配置解析 API 服务地址；缺失或无效配置时返回当前站点。 */
export function resolveApiOrigin(proxyValue, currentOrigin) {
  let proxyConfig = proxyValue;
  if (typeof proxyConfig === 'string') {
    if (!proxyConfig.trim()) return trimTrailingSlash(currentOrigin);
    try {
      proxyConfig = JSON.parse(proxyConfig.replaceAll("'", '"'));
    } catch {
      return trimTrailingSlash(currentOrigin);
    }
  }
  if (!Array.isArray(proxyConfig)) return trimTrailingSlash(currentOrigin);

  const apiProxy = proxyConfig.find(
    (entry) => Array.isArray(entry) && entry[0] === '/api' && typeof entry[1] === 'string',
  );
  return trimTrailingSlash(apiProxy?.[1] || currentOrigin);
}

/**
 * 监控页的登录地址。直接打开登录页：未登录访问首页时，Druid 跳转到 /druid/login.html，会丢掉网关的服务前缀而打不开；
 * 登录成功后它用相对地址跳到首页，不受影响。
 */
export function buildDruidUrl(servicePath, proxyValue, currentOrigin) {
  const apiOrigin = resolveApiOrigin(proxyValue, currentOrigin);
  const normalizedService = String(servicePath || '').replace(/^\/+|\/+$/g, '');
  return `${apiOrigin}/${normalizedService}/druid/login.html`;
}

function trimTrailingSlash(value) {
  return String(value || '').replace(/\/+$/, '');
}
