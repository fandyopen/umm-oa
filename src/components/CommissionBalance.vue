<template>
  <span class="commission-balance">
    <button type="button" class="amount" :aria-label="'查看' + title + '明细 ' + amount(row[field])" @click.stop="visible = true">{{ amount(row[field]) }}</button>
    <a-modal v-if="visible" :visible="visible" :width="1060" :title="title + '明细（元）'" :footer="null" @cancel="visible = false">
      <div class="balance-summary">
        <div>预估提成（未回款）<strong>{{ amount(row.estimatedCommission) }}</strong></div>
        <div>已回款提成<strong>{{ amount(row.receivedCommission) }}</strong></div>
      </div>
      <p>按账单服务月份统计，累计净回款已扣退款和冲销。已回款提成仍需财务核算、审批后入薪。</p>
      <a-table v-if="details.length" :data-source="details" :row-key="(_, index) => index" :pagination="{pageSize: 8, hideOnSinglePage: true}" :scroll="{x: 920}" size="small">
        <a-table-column title="项目 / 账单月份" :width="190">
          <template slot-scope="_, item">
            <b>{{ item.projectName }}</b>
            <small>{{ item.serviceMonth }} · {{ item.cumulative ? '原方案累计' : item.legacy ? '原方案核算月' : '账单 #' + item.statementId }}</small>
          </template>
        </a-table-column>
        <a-table-column title="人员 / 份额" :width="150">
          <template slot-scope="_, item">
            {{ item.name || '—' }}<small v-if="item.role">{{ item.role }} · {{ item.share }}%</small>
            <a-tag v-if="item.pendingAssignment" color="orange">{{ item.suggested ? '推荐，待确认' : '方案待补齐' }}</a-tag>
          </template>
        </a-table-column>
        <a-table-column v-if="details.some(item => item.commissionBase != null)" title="核定基数 / 比例" :width="148">
          <template slot-scope="_, item">
            {{ amount(item.commissionBase) }}<small v-if="item.rate != null">{{ item.basis === 'service_fee' ? '服务费' : '毛利' }} × {{ item.rate }}%</small>
          </template>
        </a-table-column>
        <a-table-column v-if="details.some(item => item.billAmount != null || item.cashReview)" title="净回款 / 应收" :width="190">
          <template slot-scope="_, item">
            <a-tag v-if="item.cashReview" color="orange">回款待核对</a-tag>
            <template v-else-if="item.billAmount != null">
              {{ amount(item.netCash) }} / {{ amount(item.billAmount) }}
              <small>{{ item.receiptPercent }}% · 截至 {{ item.asOf }}</small>
            </template>
            <template v-else>—</template>
          </template>
        </a-table-column>
        <a-table-column title="预估（未回款）" data-index="estimatedCommission" align="right" :width="130"><template slot-scope="value">{{ amount(value) }}</template></a-table-column>
        <a-table-column title="已回款提成" data-index="receivedCommission" align="right" :width="130"><template slot-scope="value">{{ amount(value) }}</template></a-table-column>
      </a-table>
      <a-empty v-else description="所选期间没有可显示的提成。请核对项目方案、人员份额及客户账单核定状态。" />
      <p v-if="details.some(item => item.pendingAssignment)" class="balance-note">销售负责人和项目负责人可按各自角色的 100% 份额预估。请在财务提成核算中确认项目人员与份额后再结算。</p>
      <p v-if="details.some(item => item.legacy)" class="balance-note">原方案沿用原核算月份及回款释放规则，人工调整和工资发放请到财务核算记录查看。</p>
    </a-modal>
  </span>
</template>
<script>
export default {
  name: 'CommissionBalance',
  props: { row: {type: Object, required: true}, field: {type: String, required: true} },
  data: () => ({ visible: false }),
  computed: {
    title() { return this.field === 'estimatedCommission' ? '预估提成（未回款）' : '已回款提成' },
    details() { return this.row.commissionDetails || [] }
  },
  methods: {
    amount(value) { return value == null ? '—' : Number(value).toLocaleString('zh-CN', {minimumFractionDigits: 2, maximumFractionDigits: 2}) }
  }
}
</script>
<style scoped>
.commission-balance .amount{border:0;background:transparent;color:var(--umm-primary-color,#1677cc);cursor:pointer;padding:0;font:inherit;font-variant-numeric:tabular-nums;overflow-wrap:anywhere;text-align:inherit}
.amount:hover,.amount:focus-visible{text-decoration:underline}
.balance-summary{display:flex;gap:32px;margin-bottom:16px;flex-wrap:wrap}
.balance-summary strong{display:block;font-size:22px}
small,.balance-note{display:block;color:var(--umm-text-secondary,#637083);font-size:12px;margin:4px 0}
.balance-note{margin-top:14px}
</style>
