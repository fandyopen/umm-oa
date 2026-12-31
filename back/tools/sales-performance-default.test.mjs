import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'

const source = fs.readFileSync(new URL('../../src/views/eos/crm/salesPerformance/index.vue', import.meta.url), 'utf8')
const component = compiler.parseComponent(source)
const dependencies = {
  moment: () => ({ startOf() { return this }, format: () => '2026-12-30' }),
  getSalesMonitor() {}, getSalesMonitorDetails() {}, saveSalesPerformanceRules() {}, commission() {},
  MonitorRecords: {}, DepartmentProfitBoard: {}, DepartmentProjectList: {},
  metrics: {}, salesRankings: [], moneyMetrics: [], currentMetrics: [], rankedPeople() {}, formatTime() {}, money() {}
}
const page = new Function(...Object.keys(dependencies), component.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))

test('sales department board opens the personnel project income tab by default', () => {
  assert.equal(page.data().tab, 'profit')
  assert.match(component.template.content, /a-tab-pane key="profit" tab="人员项目收益"/)
})
