export const roles = { MANAGER: '工装管理员', OPERATOR: '操作员', ADMIN: '系统管理员' }
export const accountActions = {
  CREATED: '新增账号',
  NAME_CHANGED: '修改姓名',
  ROLE_CHANGED: '调整角色',
  ENABLED: '启用账号',
  DISABLED: '停用账号',
  PASSWORD_RESET: '重置临时口令',
}
export const states = { IDLE: '空闲', ALLOCATED: '已分配', BORROWED: '已借出', MAINTENANCE: '维护中' }
export const phases = { PENDING: '待分配', ACTIVE: '执行中', DONE: '已完成', CANCELLED: '已取消' }
export const stamp = (value) => value?.replace('T', ' ').slice(0, 19) || '—'
export function duration(seconds) {
  if (seconds < 60) return seconds + ' 秒'
  if (seconds < 3600) return Math.floor(seconds / 60) + ' 分钟'
  if (seconds < 86400) return Math.floor(seconds / 3600) + ' 小时 ' + Math.floor((seconds % 3600) / 60) + ' 分钟'
  return Math.floor(seconds / 86400) + ' 天 ' + Math.floor((seconds % 86400) / 3600) + ' 小时'
}
export function nameOf(list, code) {
  return list.find((x) => x.code === code)?.name || code
}
let activeAccount = ''
export function setAccount(code) {
  activeAccount = code
}
export async function api(path, body) {
  const account = activeAccount
  const token = body === undefined ? null : (await api('/csrf')).token
  let response, result
  try {
    response = await fetch('/api' + path, {
      signal: AbortSignal.timeout(30000),
      headers: {
        ...(account && { 'X-Workspace-Account': account }),
        ...(token && { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token }),
      },
      ...(body === undefined ? {} : {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    })
    result = await response.json()
  } catch {
    if (!response || response.ok) {
      throw new Error(body === undefined ? '无法读取数据，请检查网络后重试。' : '未收到操作结果，请刷新核对后再试。')
    }
    result = {}
  }
  if (!response.ok) {
    if (response.status === 401 && path !== '/login' && path !== '/password' && account === activeAccount)
      window.dispatchEvent(new Event('session-ended'))
    const error = new Error(
      response.status === 429 ? '登录请求过于频繁，请稍后重试' : result.message || '请求失败，请刷新后重试',
    )
    error.status = response.status
    throw error
  }
  return result
}
