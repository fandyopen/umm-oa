<template>
  <span class="commission-balance">
    <button type="button" class="amount" :aria-label="'查看' + title + '明细 ' + balance(field)" @click.stop="visible = true">{{ balance(field) }}</button>
    <small v-if="pending.length" class="review-note">{{ reviewNotice }}</small>
    <a-modal v-if="visible" :visible="visible" :width="1060" :title="title + '明细（元）'" :footer="null" @cancel="visible = false">
      <div class="balance-summary">
        <div>预估提成（未回款）<strong>{{ balance('estimatedCommission') }}</strong></div>
        <div>已回款提成<strong>{{ balance('receivedCommission') }}</strong></div>
      </div>
      <a-alert v-if="pending.length" type="warning" show-icon :message="reviewNotice" description="未发布的账单不计入汇总。重新核查期间保留上次发布结果，点击金额可查看对应账单。" />
      <p>按账单服务月份统计，净回款已扣退款和冲销。已回款提成须经核算审批后入薪。</p>
      <a-table v-if="details.length" :data-source="details" :row-key="(_, index) => index" :pagination="{pageSize: 8, hideOnSinglePage: true}" :scroll="{x: 920}" size="small">
        <a-table-column title="项目 / 账单月份" :width="190">
          <template slot-scope="_, item">
            <b>{{ item.projectName }}</b>
            <small>{{ item.serviceMonth }} · {{ item.cumulative ? '原方案累计' : item.legacy ? '原方案核算月' : '账单 #' + item.statementId }}</small>
          </template>
        </a-table-column>
        <a-table-column title="人员 / 份额" :width="150">
          <template slot-scope="_, item">
            {{ item.name || '—' }}<small v-if="item.role">{{ item.role }}<span v-if="item.share!=null"> · {{ item.share }}%</span></small>
            <a-tag v-if="item.pendingReview" color="orange">{{ item.published ? '上次发布 · 待重新核查' : '待财务人员核查' }}</a-tag>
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
    details() { return this.row.commissionDetails || [] },
    pending() { return this.details.filter(item => item.pendingReview) },
    hidden() { return this.details.length>0 && this.details.every(item => item.published===false) },
    reviewNotice() {
      if(this.hidden) return '待财务人员核查'
      if(this.pending.every(item=>item.published))return '上次发布 · '+this.pending.length+' 项待重新核查'
      return this.pending.length+' 项待财务人员核查'
    }
  },
  methods: {
    balance(field) { return this.hidden ? '—' : this.amount(this.row[field]) },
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
.balance-note{margin-top:14px}.commission-balance .review-note{display:block;font-weight:400;line-height:1.4;font-size:12px;color:#a05a05;white-space:normal}
</style>
