// 夹具可适配多个工位。分工位统计依据有效适配关系，不能用其合计代替实物总数。
export function stationOverview(db) {
  const byCode = new Map(db.stations.map(s => [s.code, {
    ...s, fixtures: [], orders: [], counts: { IDLE: 0, ALLOCATED: 0, BORROWED: 0, MAINTENANCE: 0 },
    available: new Map(),
  }]))
  const fixtures = new Map(db.fixtures.map(f => [f.code, f]))
  for (const fit of db.fits) {
    const station = byCode.get(fit.station)
    const f = fixtures.get(fit.owner)
    if (!station || !f) continue
    station.fixtures.push(f)
    station.counts[f.state]++
    if (station.enabled && f.state === 'IDLE')
      station.available.set(f.model, (station.available.get(f.model) || 0) + 1)
  }
  const needs = new Map()
  for (const line of db.lines) {
    if (!needs.has(line.orderCode)) needs.set(line.orderCode, [])
    needs.get(line.orderCode).push(line)
  }
  for (const o of db.orders) {
    if (o.status !== 'PENDING' && o.status !== 'ACTIVE') continue
    const station = byCode.get(o.station)
    if (!station) continue
    // 同一件实物可能同时是多张待分配工单的候选，只按单预估缺口。
    const shortage = o.status === 'PENDING' && station.enabled
      ? needs.get(o.code)?.reduce((sum, l) => sum + Math.max(0, l.quantity - (station.available.get(l.model) || 0)), 0)
      : 0
    station.orders.push({ ...o, shortage })
  }
  return [...byCode.values()]
}

export function operatorTasks(db) {
  const own = new Map(db.orders.filter(o => o.operator === db.user.code && o.status === 'ACTIVE').map(o => [o.code, o]))
  return db.fixtures
    .filter(f => own.has(f.orderCode) && ['ALLOCATED', 'BORROWED'].includes(f.state))
    .map(f => ({ ...f, order: own.get(f.orderCode) }))
    .sort((a, b) => a.state.localeCompare(b.state))
}
