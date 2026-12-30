<template>
  <section class="personnel-ledger">
    <div class="ledger-counts">
      <div v-for="item in metrics" :key="item.name"><span>{{ item.name }}</span><strong>{{ item.count }}</strong></div>
    </div>
    <div class="ledger-tools">
      <a-radio-group v-if="members.length" v-model="group" button-style="solid">
        <a-radio-button value="all">全部人员</a-radio-button>
        <a-radio-button value="service">项目服务人员</a-radio-button>
        <a-radio-button value="internal">内部协作成员</a-radio-button>
      </a-radio-group>
      <a-input-search v-model="keyword" allow-clear placeholder="姓名 / 手机号 / 编号 / 岗位 / 城市 / 人员类型" style="width:320px;max-width:100%" />
      <a-select v-model="status" style="min-width:122px" aria-label="人员状态">
        <a-select-option value="all">全部状态</a-select-option>
        <a-select-option v-for="name in Object.keys(colors)" :key="name" :value="name">{{ name }}</a-select-option>
      </a-select>
      <slot name="tools" :visible="exportRows" />
    </div>
    <p class="ledger-note">在职人数只统计项目服务人员。保证期中计入在职，内部协作成员不计入外包工资和客户结算。</p>
    <a-table :data-source="visible" :loading="loading" row-key="key" :pagination="{ pageSize: 10, showTotal: n => '共 ' + n + ' 条' }" size="small" :scroll="{x:showStaffInfo ? 1200 : 1060}">
      <a-table-column key="name" title="人员" :width="154">
        <template slot-scope="_, r">
          <strong>{{ r.name }}</strong><small v-if="r.phone">{{ r.phone }}</small>
          <small v-if="r.raw.employeeNo">{{ r.raw.employeeNo }}</small>
          <small v-if="r.raw.maskedIdCard">身份证 {{ r.raw.maskedIdCard }}</small>
        </template>
      </a-table-column>
      <a-table-column key="job" title="岗位 / 分工" :width="145">
        <template slot-scope="_, r">{{ r.job || '—' }}<small>{{ r.raw.deptName }}</small></template>
      </a-table-column>
      <a-table-column v-if="showStaffInfo" key="staffInfo" title="城市 / 人员类型" :width="140">
        <template slot-scope="_, r">{{ r.raw.cityName || '—' }}<small>{{ r.raw.personnelTypeName }}</small></template>
      </a-table-column>
      <a-table-column key="source" title="人员来源" :width="138">
        <template slot-scope="_, r">
          {{ r.source }}<small v-if="r.group === 'service'">{{ r.raw.employmentEmployer === 'client' ? '客户聘用' : '本公司聘用' }}</small>
        </template>
      </a-table-column>
      <a-table-column key="dates" title="入职 / 离场日期" :width="146">
        <template slot-scope="_, r">{{ r.start || '—' }}<small v-if="r.end">离场 {{ r.end }}</small><small v-if="r.raw.createTime">录入 {{ String(r.raw.createTime).slice(0, 10) }}</small></template>
      </a-table-column>
      <a-table-column key="status" title="人员状态" :width="162">
        <template slot-scope="_, r">
          <a-tag :color="colors[r.state]">{{ r.state }}</a-tag>
          <small>{{ r.profile }}</small><pending-workflow v-if="!r.batch" :record="r.raw" />
        </template>
      </a-table-column>
      <a-table-column key="guarantee" title="保证期" :width="138">
        <template slot-scope="_, r">{{ guarantees[r.raw.guaranteeStatus] || '—' }}<small v-if="r.raw.guaranteeEnd">至 {{ r.raw.guaranteeEnd }}</small></template>
      </a-table-column>
      <a-table-column key="action" title="操作" :width="158">
        <template slot-scope="_, r">
          <span v-if="r.group === 'internal'">内部协作</span>
          <template v-else-if="r.batch">
            <span v-if="r.batch.status === 'running'">等待审批通过</span>
            <a v-else-if="canManage" @click="$emit('retry', r.batch)">修改并重新提交</a>
          </template>
          <template v-else>
            <slot name="actions" :person="r.raw" />
            <a v-if="r.raw.contractStart || r.raw.contractEnd" class="ledger-contract" @click="selected = r.raw">劳动合同</a>
          </template>
        </template>
      </a-table-column>
    </a-table>
    <a-modal :visible="!!selected" title="劳动合同期限" :footer="null" @cancel="selected = null">
      <p v-if="selected">{{ selected.nickName }}　{{ selected.contractStart || '待补录' }} ～ {{ selected.contractEnd || '—' }}</p>
    </a-modal>
  </section>
</template>
<script>
import { guaranteeStates } from '../../recruitment/shared.js'
export default {
  name: 'ProjectPersonnelLedger',
  props: {
    rows: { type: Array, default: () => [] },
    batches: { type: Array, default: () => [] },
    members: { type: Array, default: () => [] },
    canManage: Boolean,
    loading: Boolean
  },
  data: () => ({
    keyword: '', status: 'all', group: 'all', selected: null, guarantees: guaranteeStates,
    colors: { 在职中: 'green', 待审批: 'orange', 待入职: 'blue', 已退回: 'red', 已撤回: undefined, 已离职: undefined }
  }),
  computed: {
    showStaffInfo() {
      return this.group !== 'internal' && [...this.service, ...this.applications].some(r => r.raw.cityName || r.raw.personnelTypeName)
    },
    service() {
      return this.rows.map(raw => ({
        key: 'service-' + raw.id, group: 'service', raw,
        name: raw.staffName || raw.nickName, phone: raw.mobile || raw.phonenumber,
        source: raw.staffSource || '历史关联', job: raw.jobTitle || raw.positionName,
        start: raw.entryDate || raw.startDate, end: raw.endDate,
        state: raw.personnelStatus || (raw.endDate ? '已离职' : '在职中'), profile: raw.profileStatus || '已建档'
      }))
    },
    applications() {
      return this.batches.flatMap(batch => batch.rows.map(raw => ({
        key: 'apply-' + batch.id + '-' + raw.phone, group: 'service', raw, batch,
        name: raw.name, phone: raw.phone, job: raw.positionName, start: raw.startDate,
        source: batch.source === 'import' ? '批量导入' : '手动录入',
        state: { running: '待审批', rejected: '已退回', withdrawn: '已撤回' }[batch.status],
        profile: '申请 #' + batch.id + (batch.status === 'running' && batch.processTaskName ? ' · ' + batch.processTaskName : '')
      })))
    },
    internal() {
      return this.members.map(raw => ({
        key: 'internal-' + raw.userId, group: 'internal', raw, name: raw.userName,
        source: '内部协作', job: (raw.roles || []).join('、'),
        state: raw.employmentStatus === 'departed' ? '已离职' : '在职中',
        profile: raw.accountStatus === '1' ? '账号已停用' : ''
      }))
    },
    metrics() {
      return [
        { name: '服务人员', count: this.service.length },
        { name: '待审批', count: this.applications.filter(r => r.state === '待审批').length },
        { name: '在职中', count: this.service.filter(r => r.state === '在职中').length },
        { name: '保证期中', count: this.service.filter(r => r.state === '在职中' && r.raw.guaranteeStatus === 'active').length },
        { name: '已离职', count: this.service.filter(r => r.state === '已离职').length },
        { name: '内部协作', count: this.internal.length }
      ]
    },
    exportRows() {
      return this.visible.filter(r => r.group === 'service' && !r.batch).map(r => r.raw)
    },
    visible() {
      const q = this.keyword.trim().toLowerCase()
      return [...this.applications, ...this.service, ...this.internal].filter(r =>
        (this.group === 'all' || this.group === r.group) && (this.status === 'all' || this.status === r.state) &&
        [r.name, r.phone, r.raw.employeeNo, r.job, r.raw.deptName, r.raw.cityName, r.raw.personnelTypeName].some(value => String(value || '').toLowerCase().includes(q))
      )
    }
  }
}
</script>
<style scoped>
.ledger-counts { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px,1fr)); gap: 10px; margin: 16px 0; }
.ledger-counts > div { background: var(--umm-primary-light, #eff9f8); border-radius: 6px; padding: 12px 16px; }
.ledger-counts strong { display: block; font-size: 22px; color: var(--umm-primary-color, #08796f); }
.ledger-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.ledger-note, small { font-size: 12px; color: var(--umm-text-secondary, #687684); }
.ledger-note { margin: 10px 0; }
small, .ledger-contract { display: block; }
.personnel-ledger ::v-deep td { overflow-wrap: anywhere; white-space: normal; }
</style>
