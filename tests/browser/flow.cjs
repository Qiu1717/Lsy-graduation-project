// 仅由 verify_browser.py 通过标准输入传入本次内存库的地址和一次性凭据。
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { readFileSync } = require('node:fs')
const { chromium } = require('playwright')
const { base, initial, mode } = JSON.parse(readFileSync(0, 'utf8'))
assert(/^http:\/\/127\.0\.0\.1:\d+$/.test(base) && new URL(base).port !== '18761')

const errors = []
const button = (scope, name) => scope.getByRole('button', { name, exact: true })
const visible = (scope, text) => scope.getByText(text, { exact: true }).waitFor()
const dialog = page => page.getByRole('dialog')
const nav = page => page.getByRole('navigation', { name: '主导航' })

async function checkWidth(page) {
  const overflow = await page.evaluate(() =>
    [document.documentElement, ...document.querySelectorAll('dialog[open]')]
      .map(e => e.scrollWidth - e.clientWidth))
  assert(overflow.every(n => n <= 1), '页面或弹窗横向溢出 ' + overflow + 'px')
}

async function login(browser, code, width, personal = randomUUID()) {
  const mobile = width < 720
  const page = await browser.newPage({ viewport: { width, height: 844 }, isMobile: mobile, hasTouch: mobile })
  page.setDefaultTimeout(8000)
  page.on('pageerror', error => errors.push(code + ' ' + error.message))
  page.on('console', message => {
    if (message.type() !== 'error') return
    // 页面首次探测未登录会话时，Chrome 也会记录对应的 HTTP 401。
    if (message.location().url === base + '/api/me' && message.text().includes('401')) return
    errors.push(code + ' ' + message.text())
  })
  page.on('requestfailed', req => errors.push(req.url() + ' ' + req.failure().errorText))
  page.on('response', response => {
    if (response.status() < 400) return
    if (response.url() === base + '/api/me' && response.status() === 401) return
    errors.push(response.status() + ' ' + response.url())
  })
  await page.goto(base)
  if (mode === 'empty') {
    assert.equal(await page.locator('.demo-accounts').count(), 0)
    await page.getByLabel('账号', { exact: true }).fill(code)
  } else {
    await page.getByRole('button', { name: new RegExp('\\b' + code + '\\b') }).click()
  }
  assert.equal(await page.getByLabel('账号', { exact: true }).inputValue(), code)
  await page.getByLabel('密码', { exact: true }).fill(initial[code])
  await button(page, '登录').click()
  await page.getByLabel('新密码', { exact: true }).fill(personal)
  await page.getByLabel('确认新密码').fill(personal)
  await button(page, '保存并重新登录').click()
  await visible(page, '密码已更新，请使用新密码登录。')
  await page.getByLabel('密码', { exact: true }).fill(personal)
  await button(page, '登录').click()
  await visible(page, '车间工作台')
  await checkWidth(page)
  if (mobile) await button(page, '打开导航').tap()
  await nav(page).waitFor()
  assert.equal(await button(nav(page), '夹具统计').count(), code === 'operator' ? 0 : 1)
  assert.equal(await button(nav(page), '账号管理').count(), code === 'admin' ? 1 : 0)
  if (mobile) {
    await page.keyboard.press('Escape')
    await nav(page).waitFor({ state: 'hidden' })
    assert(await button(page, '打开导航').evaluate(e => e === document.activeElement))
  }
  return page
}

async function navigation(page) {
  await page.keyboard.press('Control+k')
  await dialog(page).getByRole('searchbox').fill('F-02')
  await page.keyboard.press('Enter')
  await visible(dialog(page), '维修区')
  await page.keyboard.press('Escape')
  await page.locator('.position').filter({ hasText: '精密加工' }).click()
  await button(page.locator('.station-detail'), '查看台账').click()
  await visible(page, '共 2 条记录')
  const filter = page.getByLabel('适配工位', { exact: true })
  assert.equal(await filter.inputValue(), 'A')
  await page.getByRole('textbox', { name: '搜索', exact: true }).fill('F-01')
  await visible(page, '共 1 条记录')
  await button(nav(page), '工单管理').click()
  await page.getByRole('textbox', { name: '搜索', exact: true }).fill('WO-002')
  await button(nav(page), '夹具台账').click()
  await visible(page, '共 1 条记录')
  assert.equal(await filter.inputValue(), 'A')
  await button(page, '刷新数据').click()
  await visible(page, '工作台数据已刷新')
  await button(page, '清空筛选').click()
  await visible(page, '共 8 条记录')
  await button(nav(page), '工单管理').click()
  assert.equal(await page.getByRole('textbox', { name: '搜索', exact: true }).inputValue(), 'WO-002')
  await button(nav(page), '夹具统计').click()
  await visible(page, '按型号汇总')
  await page.getByLabel('型号', { exact: true }).selectOption('M')
  await button(page, '查看统计').click()
  await visible(page, '纳入 3 件，当前空闲 2 件')
  await button(nav(page), '工位与型号').click()
  await button(nav(page), '夹具统计').click()
  await visible(page, '纳入 3 件，当前空闲 2 件')
  await button(nav(page), '工作台').click()
  console.log('通过 全局检索、工位下钻、切换菜单保留筛选及刷新')
}

async function assign(page) {
  const job = dialog(page)
  await button(page, 'WO-001').click()
  async function setQuantity(quantity) {
    await button(job, '修改工单').click()
    await job.getByLabel('件数').fill(String(quantity))
    await button(job, '保存').click()
  }
  await setQuantity(2)
  await visible(job, '可选 1 件 · 缺 1 件')
  await job.getByRole('checkbox', { name: /F-01/ }).check()
  assert(await button(job, '确认分配').isDisabled())
  await setQuantity(1)
  await job.getByText(/未入选原因/).click()
  await visible(job, /F-02\s*维护中/)
  await visible(job, /F-03\s*仅适配 B 工位/)
  assert.equal(await job.getByRole('checkbox').count(), 1)
  assert(await button(job, '确认分配').isDisabled())
  await job.getByRole('checkbox', { name: /F-01.*推荐/ }).check()
  await button(job, '确认分配').click()
  await visible(job, '执行中')
  await visible(job.getByRole('group', { name: 'F-01' }), '已分配')
  await button(job, '撤销分配').click()
  await visible(job, '待分配')
  await job.getByRole('checkbox', { name: /F-01/ }).check()
  await button(job, '确认分配').click()
  await visible(job.getByRole('group', { name: 'F-01' }), '已分配')
  // 实物刷新先于工单履历，两个请求都结束后才允许关闭弹窗。
  await job.getByRole('button', { name: '撤销分配', disabled: false }).waitFor()
  await page.keyboard.press('Escape')
  await job.waitFor({ state: 'hidden' })
  assert(await button(page, 'WO-001').evaluate(e => e === document.activeElement))
  console.log('通过 工装管理员验证缺件拦截、匹配推荐及排除原因，分配 WO-001')
}

async function borrowAndReturn(page) {
  const job = dialog(page)
  const task = page.locator('.work-row').filter({ hasText: 'WO-001' })
  await button(task, '办理领用').tap()
  const fixture = job.getByRole('group', { name: 'F-01' })
  await fixture.getByPlaceholder('填写领用用途').fill('首件定位')
  await button(fixture, '确认领用').tap()
  await visible(fixture, '已借出')
  await button(job, '关闭').tap()
  await button(task, '登记归还').tap()
  assert(await button(fixture, '确认归还').isDisabled())
  await fixture.getByRole('radio', { name: /损坏送修/ }).check()
  await fixture.getByPlaceholder('填写归还情况').fill('定位环开裂')
  await checkWidth(page)
  await button(fixture, '确认送修').tap()
  await visible(job, '已完成')
  await visible(job, '定位环开裂')
  await button(job, '关闭').tap()
  assert.equal(await task.count(), 0)
  console.log('通过 操作员手机领用、损坏送修，工单完成并移出任务列表')
}

async function repair(page) {
  await button(nav(page), '夹具台账').click()
  await page.getByRole('textbox', { name: '搜索', exact: true }).fill('F-01')
  await visible(page, '共 1 条记录')
  await button(page, '查看详情 F-01').click()
  const drawer = dialog(page)
  await visible(drawer, '维修区')
  await button(drawer, '维修').click()
  await visible(drawer, '维修中')
  await drawer.getByLabel(/维护备注/).fill('已更换定位环')
  await button(drawer, '维修完成').click()
  await visible(drawer, '已修复')
  await visible(drawer, '工装库')
  await visible(drawer, '空闲')
  await button(drawer, '关闭').click()
  console.log('通过 工装管理员登记修复，夹具返回工装库且恢复空闲')
}

async function audit(page) {
  await page.locator('.role-row').filter({ hasText: '操作员' }).tap()
  await visible(page, '共 1 个账号')
  assert.equal(await page.getByLabel('筛选角色').inputValue(), 'OPERATOR')
  await page.getByLabel('筛选角色').selectOption('')
  await visible(page, '共 3 个账号')
  await button(page, '打开导航').tap()
  await button(nav(page), '账号管理').tap()
  await visible(page, '当前账号')
  await checkWidth(page)
  await button(page, '打开导航').tap()
  await button(nav(page), '夹具统计').tap()
  await visible(page, '领用 2 件次')
  await visible(page, '归还 1 件次')
  await button(page, '送修次数').tap()
  const ranking = page.getByRole('listitem').filter({ has: button(page, 'F-01') })
  await visible(ranking, '1 次')
  await button(ranking, 'F-01').tap()
  const drawer = dialog(page)
  await visible(drawer, '首件定位')
  const events = drawer.getByRole('region', { name: '流转履历' }).locator('li b')
  assert.deepEqual((await events.allTextContents()).slice(0, 4), ['维修完成', '损坏归还送修', '登记领用', '确认分配'])
  await button(drawer, '分配').tap()
  const rounds = drawer.getByRole('region', { name: '分配记录' }).getByRole('article').filter({ hasText: 'WO-001' })
  assert.equal(await rounds.count(), 2)
  await visible(rounds, '已归还')
  await visible(rounds, '已撤销')
  await button(drawer, '维修').tap()
  await visible(drawer, '送修说明：定位环开裂')
  await visible(drawer, '维修结果：已更换定位环')
  await checkWidth(page)
  await button(drawer, '时长').tap()
  await visible(drawer, '累计维修')
  await visible(drawer, '闲置区间')
  console.log('通过 系统管理员核对账号页、借还件次、送修排行入口及四类夹具档案')
}

async function firstOrder(browser) {
  const password = randomUUID()
  const admin = await login(browser, 'admin', 1366, password)
  async function save(box) {
    await button(box, '保存').click()
    await box.waitFor({ state: 'hidden' })
  }
  for (const code of ['manager', 'operator']) {
    initial[code] = randomUUID()
    await button(admin, '新增账号').click()
    const box = dialog(admin)
    await box.getByLabel('登录账号').fill(code)
    await box.getByLabel('姓名').fill(code === 'manager' ? '工装班长' : '晚班操作员')
    await box.getByLabel('您的管理员密码').fill(password)
    await box.getByLabel('角色').selectOption(code.toUpperCase())
    await box.getByLabel(/临时口令/).fill(initial[code])
    await save(box)
  }
  const manager = await login(browser, 'manager', 1280)
  const box = dialog(manager)
  for (const [action, code, title] of [
    ['新增工位', 'A', '总装'], ['新增型号', 'M', '装配夹具'],
    ['登记夹具', 'A-1'], ['登记夹具', 'A-2'], ['登记工单', 'JOB-1'],
  ]) {
    if (code === 'A-2') await button(nav(manager), '夹具台账').click()
    if (code === 'JOB-1') await button(nav(manager), '工作台').click()
    await button(manager, action).click()
    await box.getByLabel('编号').fill(code)
    if (title) await box.getByLabel('名称').fill(title)
    if (action === '新增型号' || action === '登记夹具') await box.getByRole('checkbox').check()
    if (action === '登记工单') await box.getByLabel('件数').fill('2')
    await save(box)
  }
  await button(manager, 'JOB-1').click()
  for (const code of ['A-1', 'A-2']) await box.getByRole('checkbox', { name: new RegExp(code) }).check()
  await button(box, '确认分配').click()
  await visible(box, '执行中')
  const user = await login(browser, 'operator', 390)
  await button(user.locator('.work-row').filter({ hasText: 'A-2' }), '办理领用').tap()
  const task = dialog(user)
  const first = task.getByRole('group', { name: 'A-1' })
  const second = task.getByRole('group', { name: 'A-2' })
  await second.waitFor()
  assert(await second.evaluate(el => document.activeElement === el))
  await first.getByPlaceholder('填写领用用途').fill('留给第一件')
  await second.getByPlaceholder('填写领用用途').fill('先办理第二件')
  await button(second, '确认领用').tap()
  await visible(second, '已借出')
  assert.equal(await first.getByPlaceholder('填写领用用途').inputValue(), '留给第一件')
  await second.getByRole('radio', { name: /完好归还/ }).check()
  await button(second, '确认归还').tap()
  await second.waitFor({ state: 'hidden' })
  await visible(first, '已分配')
  await button(first, '确认领用').tap()
  await first.getByRole('radio', { name: /完好归还/ }).check()
  await button(first, '确认归还').tap()
  await visible(task, '已完成')
  await visible(task, '留给第一件')
  await visible(task, '先办理第二件')
  await checkWidth(user)
  console.log('通过 空台账建档、两件分配、指定实物聚焦、逐件备注、分批领还与结单')
}

async function run() {
  const browser = await chromium.launch({ channel: 'chrome' })
  try {
    if (mode === 'empty') {
      await firstOrder(browser)
      assert.deepEqual(errors, [])
      return
    }
    const manager = await login(browser, 'manager', 1440)
    await navigation(manager)
    await assign(manager)
    await borrowAndReturn(await login(browser, 'operator', 390))
    await repair(manager)
    await audit(await login(browser, 'admin', 320))
    assert.deepEqual(errors, [])
  } finally {
    await browser.close()
  }
}

run().catch(error => {
  console.error(error, errors)
  process.exitCode = 1
})
