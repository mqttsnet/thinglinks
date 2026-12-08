export interface DefMcpCredentialSaveVO {
  name?: string;
  expireTime?: string;
  remark?: string;
  /** 作用域码，逗号分隔；'*' 表示全部（含将来新增的能力域） */
  scope?: string;
}

/**
 * 可改名称与作用域。有效期与凭证本身签发后不可变，启停用走单独接口
 */
export interface DefMcpCredentialUpdateVO {
  id: string;
  name: string;
  scope?: string;
}

/**
 * 可勾选的作用域。清单由服务端下发，前端不硬编码——
 * 后端加了新能力域而前端没跟上的话，用户永远勾不到它
 */
export interface McpScopeOptionResultVO {
  code: string;
  label: string;
}

/**
 * 列表项，只含脱敏凭证
 */
export interface DefMcpCredentialResultVO {
  id?: string;
  name?: string;
  keyMask?: string;
  status?: boolean;
  expireTime?: string;
  lastUsedTime?: string;
  lastUsedIp?: string;
  remark?: string;
  scope?: string;
  createdTime?: string;
  createdBy?: string;
  updatedTime?: string;
  updatedBy?: string;
  echoMap?: any;
}

/**
 * 详情，含明文凭证，仅在查看时单独获取
 */
export interface DefMcpCredentialDetailResultVO {
  id?: string;
  name?: string;
  credential?: string;
  status?: boolean;
  expireTime?: string;
  lastUsedTime?: string;
  lastUsedIp?: string;
  remark?: string;
  scope?: string;
  /** 配置文件形态，外层带 mcpServers 容器，访问地址由后端下发 */
  clientConfig?: string;
  /** 单条目形态，只有服务器本身，供一次只接受一个服务器的接入工具使用 */
  serverEntryConfig?: string;
}

/**
 * 新建结果，含明文凭证
 */
export interface DefMcpCredentialCreateResultVO {
  id?: string;
  name?: string;
  credential?: string;
  expireTime?: string;
  /** 配置文件形态，外层带 mcpServers 容器，访问地址由后端下发 */
  clientConfig?: string;
  /** 单条目形态，只有服务器本身，供一次只接受一个服务器的接入工具使用 */
  serverEntryConfig?: string;
}
