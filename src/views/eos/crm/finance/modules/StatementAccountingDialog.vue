<template>
  <a-modal :visible="!!statement" title="财务核定毛利与提成" :width="760" :confirm-loading="busy" :mask-closable="!busy" :closable="!busy" :body-style="{ maxHeight: '72vh', overflowY: 'auto' }" :ok-text="estimated ? '保存预计核算' : '确认核定'" @cancel="close" @ok="submit">
    <template v-if="statement">
      <a-alert class="notice" type="info" show-icon message="此处保留账单毛利及原方式提成基数。采用各部门字典规则的项目，请从账单「部门提成核定」填写成本与运营分摊；该方案以部门核定结果计算，不叠加原方式提成。" />
      <a-alert class="notice" show-icon :type="estimated ? 'warning' : 'info'" :message="estimated ? '尚未实际开票，按客户账单金额预计核算；开票后须重新核定，预计金额不进入提成。' : '按本账单实际开票金额自动计算毛利；完成核定后，提成仍按确认净回款进度及已有提成比例核算。'" />
      <a-alert v-if="statement.accountingNeedsReview" class="notice" type="warning" show-icon message="实际开票金额已变化，旧毛利与提成基数暂停使用，请按最新金额重新核对。" />
      <a-descriptions bordered size="small" :column="2" class="notice">
        <a-descriptions-item label="项目">{{ statement.projectName || '历史合同级账单' }}</a-descriptions-item>
        <a-descriptions-item label="服务月份">{{ statement.serviceMonth }}</a-descriptions-item>
        <a-descriptions-item label="客户账单金额">{{ money(statement.amount) }} 元</a-descriptions-item>
        <a-descriptions-item label="已实际开票（含税）">{{ money(statement.invoicedAmount) }} 元</a-descriptions-item>
        <a-descriptions-item label="已确认净回款">{{ money(statement.netReceivedAmount) }} 元</a-descriptions-item>
        <a-descriptions-item :label="estimated ? '预计核算基数' : '本次核算基数'"><strong>{{ money(statement.accountingBasisAmount) }} 元</strong></a-descriptions-item>
      </a-descriptions>
      <p v-if="!estimated && Number(statement.invoicedAmount) < Number(statement.amount)" class="hint">当前为部分开票，请填写已开票部分对应的成本和税费；后续补开发票后须重新核定。</p>
      <a-form-model layout="vertical">
        <a-form-model-item label="公司直接成本（元）" required>
          <a-input-number v-model="form.directCostAmount" :min="0" :max="999999999999.99" :precision="2" class="full" placeholder="填写本次核算基数对应的成本" />
          <div class="hint">包括工资、社保、公积金、商保及其他实际成本；由财务核定，不自动取交接表或员工工资。</div>
        </a-form-model-item>
        <a-form-model-item label="项目税费（未计入上述成本部分，元）">
          <a-input-number v-model="form.accountingTaxAmount" :min="0" :max="999999999999.99" :precision="2" class="full" />
          <div class="hint">开票基数采用含税金额，填写本次应扣税费；已计入成本的税费不重复填写，不能直接把合同加收比例当作税率。</div>
        </a-form-model-item>
        <a-form-model-item label="提成基数口径">
          <a-radio-group v-model="form.commissionBasis"><a-radio value="gross_margin">按毛利</a-radio><a-radio value="service_fee">按服务费／差价</a-radio></a-radio-group>
          <div class="hint">这里只核定本账单的计算基数，提成比例和人员分配继续沿用提成核算中配置的规则。</div>
        </a-form-model-item>
        <a-form-model-item :label="'服务费／差价（元）' + (form.commissionBasis === 'service_fee' ? '' : '，选填')" :required="form.commissionBasis === 'service_fee'">
          <a-input-number v-model="form.serviceFeeAmount" :min="0" :max="999999999999.99" :precision="2" class="full" placeholder="服务费与开票总额分别记录" />
        </a-form-model-item>
        <a-alert v-if="preview.error" class="notice" type="warning" show-icon :message="preview.error" />
        <div v-else class="accounting-result notice">
          <div><span>{{ estimated ? '预计毛利' : '核定毛利' }}（自动计算）</span><strong :class="{ loss: Number(preview.grossMargin) < 0 }">{{ preview.grossMargin }} 元</strong></div>
          <p>核算基数 − 公司直接成本 − 项目税费</p>
          <div><span>{{ estimated ? '预计可提成基数' : '核定可提成基数' }}</span><strong>{{ preview.commissionableAmount }} 元</strong></div>
          <p>{{ form.commissionBasis === 'gross_margin' ? '按毛利计提，亏损时基数为 0。' : '按单独核定的服务费／差价计提。' }}{{ estimated ? '当前未开票，实际可结算基数暂为 0。' : '尚未回款不结算；部分回款按比例计算，达到本次基数后不重复计提。' }}</p>
        </div>
        <a-form-model-item label="核算备注"><a-textarea v-model="form.remark" :rows="2" :max-length="2000" /></a-form-model-item>
      </a-form-model>
    </template>
  </a-modal>
</template>
<script>
import { financeMoney } from '../history.js'
import { statementAccountingPreview } from '../statementAccounting.js'
export default {
  name: 'StatementAccountingDialog',
  props: { statement: { type: Object, default: null }, busy: Boolean },
  data: () => ({ form: {} }),
  computed: {
    estimated() { return this.statement?.accountingBasisSource !== 'invoice' },
    preview() { return this.statement ? statementAccountingPreview(this.statement, this.form) : {} }
  },
  watch: {
    statement: {
      immediate: true,
      handler(row) {
        this.form = row ? { directCostAmount: row.directCostAmount ?? undefined, accountingTaxAmount: row.accountingTaxAmount ?? 0, commissionBasis: row.commissionBasis || 'gross_margin', serviceFeeAmount: row.serviceFeeProvided ? row.serviceFeeAmount ?? undefined : undefined, remark: '' } : {}
      }
    }
  },
  methods: {
    money: financeMoney,
    close() { if (!this.busy) this.$emit('close') },
    submit() {
      if (this.busy || !this.statement) return
      if (this.preview.error) return this.$message.warning(this.preview.error)
      this.$emit('save', { ...this.form, id: this.statement.id, revision: this.statement.revision, invoicedAmount: this.statement.invoicedAmount, accountingBasisAmount: this.statement.accountingBasisAmount })
    }
  }
}
</script>
<style scoped>
.full { width: 100%; }
.notice { margin-bottom: 16px; }
.hint, .accounting-result p { color: #8590a2; font-size: 12px; line-height: 1.6; }
.accounting-result { padding: 16px; border: 1px solid #e5e9ee; border-radius: 6px; background: #fafcfc; }
.accounting-result > div { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 8px; }
.accounting-result strong { color: var(--umm-primary, #0eb3a2); font-size: 18px; }
.accounting-result .loss { color: #cf1322; }
.accounting-result p:last-child { margin-bottom: 0; }
</style>
