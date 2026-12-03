export const roles = { MANAGER: '工装管理员', OPERATOR: '操作员', ADMIN: '系统管理员' }
export const states = { IDLE: '空闲', ALLOCATED: '已分配', BORROWED: '已借出', MAINTENANCE: '维护中' }
export const phases = { PENDING: '待分配', ACTIVE: '执行中', DONE: '已完成' }
export const stamp = (value) => value?.replace('T', ' ').slice(0, 19) || '—'
export const duration = (s) =>
  s < 60
    ? s + ' 秒'
    : s < 3600
      ? Math.floor(s / 60) + ' 分钟'
      : Math.floor(s / 3600) + ' 小时 ' + Math.floor((s % 3600) / 60) + ' 分钟'
export function nameOf(list, code) {
  return list.find((x) => x.code === code)?.name || code
}
export async function api(path, body) {
  const token = body === undefined ? null : (await api('/csrf')).token
  const response = await fetch(
    '/api' + path,
    body === undefined
      ? {}
      : {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token },
          body: JSON.stringify(body),
        },
  )
  const result = await response.json().catch(() => ({}))
  if (!response.ok) {
    if (response.status === 401 && path !== '/login' && path !== '/password')
      window.dispatchEvent(new Event('session-ended'))
    const error = new Error(
      response.status === 429 ? '登录请求过于频繁，请稍后重试' : result.message || '请求失败，请刷新后重试',
    )
    error.status = response.status
    throw error
  }
  return result
}
