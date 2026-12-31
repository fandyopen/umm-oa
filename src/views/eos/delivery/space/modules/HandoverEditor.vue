<template>
  <a-form-model layout="vertical">
    <a-alert class="notice" type="info" show-icon message="按实际签约与交接约定填写，支持多段文字。客户资料仅预填供核对；保存后随本交接版本保留，不会改写客户档案或自动生成财务账单。" />
    <h3>项目基本信息</h3>
    <a-row type="flex" :gutter="20">
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="甲方公司"><a-input :value="form.partyAName || form.customerName || project.customerName" disabled /></a-form-model-item
      ></a-col>
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="乙方主体"><a-input v-model="form.partyBName" :max-length="500" placeholder="请填写合同乙方签约主体全称，以合同为准" /></a-form-model-item
      ></a-col>
      <a-col :md="12" :xs="24">
        <a-form-model-item label="合作类型" required class="cooperation-type">
          <a-select :value="form.serviceType" show-search option-filter-prop="children" placeholder="请选择合作类型" @change="selectServiceType">
            <a-select-option v-for="t in serviceTypeOptions" :key="t.value" :value="t.value" :disabled="!!t.disabled">{{ t.label }}{{ (form.suggestedTypes || []).includes(t.value) ? ' · 商机推荐' : '' }}</a-select-option>
          </a-select>
          <small v-if="!form.serviceType">合同未设置分类，请按本次合作内容选择。</small>
        </a-form-model-item>
      </a-col>
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="合同期限"><a-input :value="(form.startDate || project.projectStartDate || '—') + ' ～ ' + (form.endDate || project.projectEndDate || '—')" disabled /></a-form-model-item
      ></a-col>
      <a-col v-for="f in basicFields" :key="f[0]" :md="12" :xs="24"
        ><a-form-model-item :label="f[1]"><a-input v-model="form[f[0]]" :max-length="f[3]" :placeholder="f[2]" /></a-form-model-item
      ></a-col>
    </a-row>
    <a-form-model-item v-if="form.salesContact" label="客户对接人"><a-input v-model="form.salesContact" /></a-form-model-item>
    <a-form-model-item v-if="form.customerFiles && form.customerFiles.length" label="客户相关资料">
      <a v-for="file in form.customerFiles" :key="file.url" :href="file.url" target="_blank" rel="noopener noreferrer" class="tw-mr-4">{{ file.name }}</a>
    </a-form-model-item>
    <a-form-model-item label="岗位名称及项目初始人数">
      <a-table :data-source="form.positions || []" :pagination="false" size="small" :row-key="(_, i) => i" :scroll="{ x: 680 }">
        <a-table-column title="岗位名称"
          ><template slot-scope="_, r"><a-input v-model="r.name" :max-length="200" placeholder="服务岗位，不创建招聘 JD" /></template
        ></a-table-column>
        <a-table-column title="初始人数" :width="130"
          ><template slot-scope="_, r"><a-input-number v-model="r.count" :min="0" :max="100000" :precision="0" /></template
        ></a-table-column>
        <a-table-column title="人员所在地"
          ><template slot-scope="_, r"><a-input v-model="r.location" :max-length="200" /></template
        ></a-table-column>
        <a-table-column title="岗位说明"
          ><template slot-scope="_, r"><a-input v-model="r.remark" :max-length="1000" /></template
        ></a-table-column>
        <a-table-column title="操作" :width="70"
          ><template slot-scope="_, r, i"><a @click="form.positions.splice(i, 1)">移除</a></template></a-table-column
        >
      </a-table>
      <a-button icon="plus" @click="addPosition">添加岗位</a-button><span class="total">初始人数合计：{{ initialCount }} 人</span>
      <a-input v-model="form.initialHeadcountNote" class="notice" :max-length="1000" placeholder="初始人数／增员说明，例如：当前2人，后续预计增至10人以上" />
    </a-form-model-item>
    <a-row :gutter="20">
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="商保类型"><a-input v-model="form.commercialInsuranceType" :max-length="500" placeholder="填写险种；不涉及可填“无”" /></a-form-model-item
      ></a-col>
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="商保费用"><a-input v-model="form.commercialInsuranceCost" :max-length="500" placeholder="填写金额、单位及承担方，例如：元/人/年；不涉及可填“无”" /></a-form-model-item
      ></a-col>
      <a-col v-for="f in schedules" :key="f[0]" :md="12" :xs="24"
        ><a-form-model-item :label="f[1]">
          <a-select v-model="form[f[0] + 'MonthOffset']" style="width: 90px"><a-select-option :value="0">每月</a-select-option><a-select-option :value="1">次月</a-select-option></a-select>
          <a-input-number v-model="form[f[0] + 'Day']" :min="1" :max="31" :precision="0" style="width: 80px" />
          <a-select v-model="form[f[0] + 'Timing']" style="width: 90px"><a-select-option value="on">日</a-select-option><a-select-option value="by">日前</a-select-option></a-select>
          <small>按约定选择日期及“日前／当日”；小月按月末。</small>
        </a-form-model-item></a-col
      >
    </a-row>
    <a-form-model-item label="社保情况"><a-textarea v-model="form.socialInsurance" :rows="4" :max-length="4000" :placeholder="textFields[0][2]" /></a-form-model-item>
    <h3>开票信息／开票类型</h3>
    <a-form-model-item label="粘贴开票信息，自动识别">
      <a-textarea v-model="invoiceSource" :rows="4" :max-length="12000" placeholder="在此粘贴整段开票资料，支持一行或多行。例如：开票类型：差额普票 公司名称 纳税人识别号：… 银行账号：… 开户银行：…" @paste.prevent="pasteInvoice" />
      <div class="recognition-actions"><a-button icon="scan" @click="recognizeInvoice">识别并填入</a-button><span>仅填入识别出的字段，其余内容保留；请核对后保存交接草稿。</span></div>
      <a-alert v-if="invoiceRecognition" :type="invoiceWarnings.length ? 'warning' : 'success'" show-icon :message="invoiceRecognition" :description="invoiceWarnings.join('；')" />
    </a-form-model-item>
    <a-row :gutter="20">
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="发票类型"
          ><a-select v-model="form.invoiceType" allow-clear placeholder="请选择"
            ><a-select-option value="special">增值税专用发票</a-select-option><a-select-option value="ordinary">增值税普通发票</a-select-option></a-select
          ></a-form-model-item
        ></a-col
      >
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="计税方式"
          ><a-select v-model="form.taxMethod" allow-clear placeholder="请选择"
            ><a-select-option value="general">一般计税</a-select-option><a-select-option value="difference">差额计税</a-select-option><a-select-option value="exempt">免税／其他</a-select-option></a-select
          ></a-form-model-item
        ></a-col
      >
      <a-col :span="24"
        ><a-form-model-item label="发票类目（客户特殊要求）"><a-input v-model="form.invoiceCategory" :max-length="1000" placeholder="按客户确认的开票类目填写" /></a-form-model-item
      ></a-col>
      <a-col v-for="f in invoiceFields" :key="f[0]" :md="12" :xs="24"
        ><a-form-model-item :label="f[1]"
          ><a-input v-model="form[f[0]]" :max-length="f[2]" :placeholder="f[1].includes('账号') || f[0] === 'invoiceTaxNumber' ? '文本保存，保留前导0和完整号码' : '请核对客户开票资料'" /></a-form-model-item
      ></a-col>
    </a-row>
    <h3>结算与履约约定</h3>
    <a-form-model-item v-for="f in textFields.slice(1)" :key="f[0]" :label="f[1]"><a-textarea v-model="form[f[0]]" :rows="f[3]" :max-length="12000" :placeholder="f[2]" /></a-form-model-item>
    <a-collapse class="notice"
      ><a-collapse-panel key="extra" header="其他补充说明（可选）"
        ><a-form-model-item v-for="f in extraFields" :key="f[0]" :label="f[1]"><a-textarea v-model="form[f[0]]" :rows="3" :max-length="4000" /></a-form-model-item></a-collapse-panel
    ></a-collapse>
    <a-form-model-item v-if="isChange" label="本次变更说明"><a-textarea v-model="form.changeSummary" :rows="3" :max-length="4000" placeholder="说明与上一执行版本相比有哪些变化" /></a-form-model-item>
    <slot />
  </a-form-model>
</template>
<script>
import { handoverTextFields, handoverInvoiceFields, handoverDraft, contractCooperationType, parseInvoiceInfo } from '../handoverFields.js'
export default {
  name: 'ProjectHandoverEditor',
  props: { value: { type: Object, required: true }, project: { type: Object, required: true }, serviceTypes: { type: Array, default: () => [] }, isChange: Boolean },
  data() {
    return {
      form: handoverDraft(this.value),
      invoiceSource: '',
      invoiceRecognition: '',
      invoiceWarnings: [],
      textFields: handoverTextFields,
      invoiceFields: handoverInvoiceFields,
      basicFields: [
        ['businessNature', '实际业务性质补充', '例如：半风险劳务外包；无需补充可留空', 500],
        ['industry', '甲方行业', '客户所属行业', 4000],
        ['location', '项目人员所在地', '可填写多个城市或服务地点', 4000],
        ['handoverPersonName', '交接人／业务负责人', '默认带入销售负责人，可按实际交接人核对', 200]
      ],
      schedules: [
        ['collection', '项目收款日期'],
        ['payroll', '发薪日期']
      ],
      extraFields: [
        ['housingFund', '公积金补充说明'],
        ['commercialInsurance', '商保补充说明'],
        ['remark', '其他备注']
      ]
    }
  },
  watch: {
    value(value) {
      if (value !== this.form) this.form = handoverDraft(value)
    },
    form: {
      deep: true,
      handler(value) {
        this.$emit('input', value)
      }
    }
  },
  computed: {
    serviceTypeOptions() {
      const options = this.serviceTypes || []
      const current = this.form.serviceType
      if (!current || options.some(option => option.value === current)) return options
      const type = contractCooperationType(this.project)
      const label = this.form.serviceTypeLabel || (current === type.value && type.label)
      return [...options, { value: current, label: label || '当前合作类型（未启用或选项未加载）', disabled: true }]
    },
    initialCount() {
      return (this.form.positions || []).reduce((sum, p) => sum + Number(p.count || 0), 0)
    }
  },
  methods: {
    selectServiceType(value) {
      const option = this.serviceTypes.find(item => item.value === value)
      if (!option || option.disabled) return
      this.$set(this.form, 'serviceType', value)
      this.$set(this.form, 'serviceTypeLabel', option.label)
    },
    pasteInvoice(event) {
      const pasted = event.clipboardData?.getData('text') || ''
      if (!pasted) return
      const start = event.target.selectionStart ?? this.invoiceSource.length
      const end = event.target.selectionEnd ?? start
      this.invoiceSource = (this.invoiceSource.slice(0, start) + pasted + this.invoiceSource.slice(end)).slice(0, 12000)
      this.recognizeInvoice()
    },
    recognizeInvoice() {
      const { fields, warnings } = parseInvoiceInfo(this.invoiceSource)
      const labels = { invoiceType: '发票类型', taxMethod: '计税方式', invoiceCategory: '发票类目', ...Object.fromEntries(this.invoiceFields.map(f => [f[0], f[1]])) }
      for (const [key, value] of Object.entries(fields)) this.$set(this.form, key, value)
      this.invoiceWarnings = warnings
      const keys = Object.keys(fields)
      this.invoiceRecognition = keys.length ? '已填入：' + keys.map(key => labels[key]).join('、') : '未识别出可填入的开票信息，请检查资料中的字段名称和内容'
      if (!keys.length && !warnings.length) this.invoiceWarnings = ['支持公司名称、纳税人识别号、银行账号、开户银行、开户网点、开户行行号等标注。']
    },
    addPosition() {
      if (!this.form.positions) this.$set(this.form, 'positions', [])
      this.form.positions.push({ name: '', count: 0, location: '', remark: '' })
    }
  }
}
</script>
<style scoped>
.recognition-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 10px 0;
  flex-wrap: wrap;
}
.recognition-actions span {
  color: #7b8190;
}
.notice {
  margin: 16px 0;
}
.cooperation-type small {
  line-height: 24px;
  margin-top: 2px;
}
small {
  display: block;
  color: #7b8190;
  margin-top: 6px;
}
.total {
  margin-left: 16px;
}
h3 {
  margin: 24px 0 16px;
}
</style>
