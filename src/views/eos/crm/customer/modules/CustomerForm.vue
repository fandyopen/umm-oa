<template>
  <a-spin :spinning="loading">
    <a-alert
      v-if="copySourceId"
      type="info"
      show-icon
      message="已复制基础资料、联系人和银行账户，请修改公司名称并填写新客户税号后保存。"
      description="客户编号留空自动生成，负责人默认为当前用户，合作状态重置为潜在客户；合作数据、合同、回款及跟进历史不复制。"
      class="tw-mb-4"
    />
    <a-form-model ref="form" :model="form" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }">
      <div class="form-section-title">商机基本信息 <a-tag color="blue">{{ form.pipelineStage || '待跟进' }}</a-tag></div>
      <a-row type="flex" :gutter="16">
        <a-col :xs="24" :md="12">
          <a-form-model-item label="企业全称" prop="name">
            <a-input v-model="form.name" placeholder="请输入公司全称" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="业务负责人" required>
            <department-member-select v-model="form.ownerUserId" :members="owners" placeholder="请选择负责人"
              empty-text="暂无可选成员，请检查业务部门配置及数据权限" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="商机来源">
          <choice-tags v-model="form.customerSource" title="一级来源" :options="options.sources" @change="form.sourceDetail = ''; form.sourceNote = ''" />
        </a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="来源明细">
          <choice-tags v-model="form.sourceDetail" title="二级来源明细" :options="sourceDetails" :empty="form.customerSource ? '暂无明细，请在字典中配置' : '请先选择商机来源'" />
        </a-form-model-item></a-col>
        <a-col v-if="form.customerSource" :span="24"><a-form-model-item label="来源说明" :label-col="{span:3}" :wrapper-col="{span:21}">
          <a-input v-model="form.sourceNote" placeholder="选填，如介绍人或招标项目名称" :max-length="500" />
        </a-form-model-item></a-col>
      </a-row>
      <sales-fields v-if="canMaintainSale" v-model="sales" :options="options" :required="!form.opportunityId || !!(form.opportunityTypes || []).length" @busy="uploading=$event" />
      <a-alert v-else-if="form.salesPending" type="info" :message="form.salesPending + '，本次只保存客户资料。'" show-icon />
      <a-alert v-else-if="!form.pipelineContract" type="info" message="当前可维护客户资料，商机由有权限的销售人员维护。" show-icon />
      <div class="form-section-title section-gap">企业资料</div>
      <a-row type="flex" :gutter="16">
        <a-col :xs="24" :md="12">
          <a-form-model-item label="行业" prop="industry">
            <choice-tags v-model="form.industry" title="选择行业" :options="options.industries" searchable />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="企业规模">
            <choice-tags v-model="form.companyScale" title="选择企业规模" :options="options.scales" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="地区">
            <area-field v-model="form.region" :code.sync="form.regionCode" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="企业性质">
            <a-select v-model="form.enterpriseNature" allow-clear placeholder="请选择企业性质">
              <a-select-option v-if="form.enterpriseNature && !hasOption('natures', form.enterpriseNature)" :value="form.enterpriseNature" disabled>{{ form.enterpriseNature }}（历史选项）</a-select-option>
              <a-select-option v-for="item in options.natures" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="合作状态">
            <a-select v-model="form.cooperationStatus" placeholder="请选择合作状态">
              <a-select-option v-for="item in options.statuses" :key="item" :value="item">{{ item }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
      </a-row>
      <div class="form-section-head">
        <div>
          <div class="form-section-title">对接人</div>
          <div class="form-section-desc">一个客户可以维护多个联系人，决策权限为自由标签。</div>
        </div>
        <a-button size="small" ghost type="primary" icon="plus" @click="addContact">添加对接人</a-button>
      </div>
      <div v-if="!form.sealMerchantUsers.length" class="empty-block">暂无对接人</div>
      <div v-for="(contact, index) in form.sealMerchantUsers" :key="contact._key || index" class="contact-row">
        <a-row :gutter="10">
          <a-col :xs="24" :md="5">
            <a-input v-model="contact.name" placeholder="对接人姓名" />
          </a-col>
          <a-col :xs="24" :md="5">
            <a-input v-model="contact.position" placeholder="职位" />
          </a-col>
          <a-col :xs="24" :md="4">
            <a-input v-model="contact.phone" placeholder="联系方式" />
          </a-col>
          <a-col :xs="24" :md="4">
            <a-input v-model="contact.wechat" placeholder="微信" />
          </a-col>
          <a-col :xs="24" :md="4">
            <a-input v-model="contact.email" placeholder="邮箱" />
          </a-col>
          <a-col :xs="24" :md="2">
            <a-checkbox :checked="contact.primaryContact === '1'" @change="event => setPrimaryContact(index, event.target.checked)"> 首要 </a-checkbox>
          </a-col>
        </a-row>
        <a-row :gutter="10">
          <a-col :xs="24" :md="18">
            <a-input v-model="contact.decisionRole" placeholder="决策权限，例如：最终决策、技术评估、商务谈判" />
          </a-col>
          <a-col :xs="20" :md="5">
            <a-input v-model="contact.remark" placeholder="备注" />
          </a-col>
          <a-col :xs="4" :md="1">
            <a-button type="link" icon="delete" @click="removeContact(index)" />
          </a-col>
        </a-row>
      </div>

      <div v-if="form.id" class="record-summary">
        <div class="form-section-title">跟进与签约</div>
        <a-descriptions :column="2" size="small">
          <a-descriptions-item label="最新跟进阶段">{{ form.opportunityStage || form.pipelineStage }}</a-descriptions-item>
          <a-descriptions-item label="最新跟进时间">{{ form.lastFollowupTime || '尚未跟进' }}</a-descriptions-item>
          <a-descriptions-item label="跟进结果">{{ form.lastFollowupResult || '—' }}</a-descriptions-item>
          <a-descriptions-item label="下步行动及时间">{{ form.nextFollowupPlan || '—' }} {{ form.nextFollowupTime }}</a-descriptions-item>
          <a-descriptions-item v-if="form.signStatus" label="签约状态">{{ form.signStatus }}</a-descriptions-item>
          <a-descriptions-item v-if="form.signStatus" label="合同签约时间">{{ form.signedDate || '—' }}</a-descriptions-item>
          <a-descriptions-item v-if="form.signStatus" label="签约服务费">{{ form.signedServiceFee || '待项目确认' }}</a-descriptions-item>
        </a-descriptions>
        <small>点击下方「保存并跟进」记录新进展。正式签约信息和商务合同附件由关联合同更新。</small>
      </div>
      <a-collapse :bordered="false" class="form-collapse">
        <a-collapse-panel key="tax" header="地址、备注与开票资料">
          <a-row type="flex" :gutter="16">
            <a-col :span="24">
              <a-form-model-item label="地址" :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }">
                <a-input v-model="form.address" placeholder="请输入客户地址" />
              </a-form-model-item>
            </a-col>
            <a-col :span="24">
              <a-form-model-item label="备注" :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }">
                <a-textarea v-model="form.remark" :auto-size="{ minRows: 2, maxRows: 5 }" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="12"><a-form-model-item label="税号">
              <a-input v-model="form.taxNumber" placeholder="用于防止重复建档" />
            </a-form-model-item></a-col>
            <a-col :xs="24" :md="12"><a-form-model-item label="纳税人类别">
              <a-select v-model="form.taxpayerType" allow-clear>
                <a-select-option v-if="form.taxpayerType && !hasOption('taxpayers', form.taxpayerType)" :value="form.taxpayerType" disabled>{{ form.taxpayerType }}（历史选项）</a-select-option>
                <a-select-option v-for="item in options.taxpayers" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
              </a-select>
            </a-form-model-item></a-col>
          </a-row>
        </a-collapse-panel>
        <a-collapse-panel v-if="isUpdate" key="cooperation" header="历史合作数据">
          <a-row type="flex" :gutter="16">
            <a-col :xs="24" :md="8">
              <a-form-model-item label="合作职位数">
                <a-input-number v-model="form.cooperationPositions" :disabled="form.recruitmentManaged" :min="0" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="推荐人数">
                <a-input-number v-model="form.referralCount" :disabled="form.recruitmentManaged" :min="0" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="入职人数">
                <a-input-number v-model="form.hireCount" :disabled="form.recruitmentManaged" :min="0" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="合同金额">
                <a-input-number v-model="form.contractAmount" :disabled="form.contractManaged" :min="0" :precision="2" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="回款金额">
                <a-input-number v-model="form.receivedAmount" :disabled="form.contractManaged" :min="0" :precision="2" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="合同到期">
                <a-date-picker v-model="form.contractExpireDate" :disabled="form.contractManaged" value-format="YYYY-MM-DD" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-model-item label="最近回款">
                <a-date-picker v-model="form.lastPaymentDate" :disabled="form.contractManaged" value-format="YYYY-MM-DD" class="tw-w-full" />
              </a-form-model-item>
            </a-col>
          </a-row>
        </a-collapse-panel>
        <a-collapse-panel key="bank" header="银行账户">
          <div class="form-section-head">
            <span class="form-section-desc">沿用原客商银行账户能力。</span>
            <a-button size="small" ghost type="primary" icon="plus" @click="form.sealMerchantAccounts.push({})">添加账户</a-button>
          </div>
          <div v-for="(account, index) in form.sealMerchantAccounts" :key="account.id || index" class="account-row">
            <a-input v-model="account.account" placeholder="银行账号" />
            <a-input v-model="account.accountName" placeholder="账号名称" />
            <a-input v-model="account.bank" placeholder="开户银行" />
            <a-button type="link" icon="delete" @click="form.sealMerchantAccounts.splice(index, 1)" />
          </div>
        </a-collapse-panel>
      </a-collapse>

      <div class="form-actions">
        <a-button :disabled="saving" @click="$emit('close')">取消</a-button>
        <a-button v-if="canModule('customer','track') && form.publicPool !== '1'" :disabled="loading || uploading || loadFailed || saving" @click="handleSubmit(true)">保存并跟进</a-button>
        <a-button type="primary" :loading="saving" :disabled="loading || uploading || loadFailed" @click="handleSubmit(false)">保存</a-button>
      </div>
    </a-form-model>
  </a-spin>
</template>

<script>
import { addCustomer, getCustomer, listCustomerOwners, updateCustomer } from '/src/api/eos/crm/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '../../moduleContexts.js'
import SalesFields from './SalesFields.vue'
import { salesDraft, salesFields } from '../pipeline.js'
import ChoiceTags from './ChoiceTags.vue'
import AreaField from './AreaField.vue'
import { loadCustomerDictionaries } from '../customerDictionaries.js'

const cooperationStatuses = ['潜在客户', '初步接洽', '合作中', '重点客户', '暂停合作', '已流失']

function emptyForm() {
  return {
    serial: '',
    name: '',
    type: '客户',
    industry: '',
    companyScale: '',
    region: '',
    enterpriseNature: '',
    customerSource: '', sourceDetail: '', sourceNote: '', regionCode: '',
    cooperationStatus: '潜在客户',
    ownerUserId: null,
    address: '',
    taxNumber: '',
    taxpayerType: '',
    remark: '',
    cooperationPositions: 0,
    referralCount: 0,
    hireCount: 0,
    contractAmount: 0,
    receivedAmount: 0,
    contractExpireDate: '',
    lastPaymentDate: '',
    sealMerchantUsers: [],
    sealMerchantAccounts: [],
    collaboratorIds: []
  }
}

function copyCustomerForm(data) {
  const form = emptyForm()
  const fields = ['name', 'industry', 'companyScale', 'region', 'enterpriseNature', 'customerSource', 'sourceDetail', 'sourceNote', 'regionCode', 'address', 'taxpayerType', 'remark']
  fields.forEach(field => {
    if (data[field] != null) form[field] = data[field]
  })
  const copyFields = (item, keys) => Object.fromEntries(keys.map(key => [key, item[key] ?? '']))
  form.sealMerchantUsers = (data.sealMerchantUsers || []).map(contact => copyFields(contact, ['name', 'position', 'phone', 'wechat', 'email', 'decisionRole', 'primaryContact', 'remark']))
  form.sealMerchantAccounts = (data.sealMerchantAccounts || []).map(account => copyFields(account, ['account', 'accountName', 'bank', 'remark']))
  return form
}

export default {
  name: 'CustomerForm',
  mixins: [withModuleContexts({ customer: crmModules.customer, opportunity: crmModules.opportunity })],
  components: { ChoiceTags, AreaField, SalesFields },
  computed: {
    sourceDetails() { return (this.options.details || []).filter(item => item.value.startsWith(this.form.customerSource + '_')) },
    canMaintainSale() {
      return this.form.publicPool !== '1' && !this.form.salesPending && !this.form.salesRestricted &&
        !(this.form.pipelineContract && !this.form.opportunityId) &&
        this.canViewModule('opportunity') && this.canModule('opportunity', this.form.opportunityId ? 'edit' : 'add')
    }
  },
  props: {
    isUpdate: { type: Boolean, default: false },
    updateRow: { type: Object, default: () => ({}) },
    copySourceId: { type: [Number, String], default: null }
  },
  data() {
    return {
      loading: false,
      loadFailed: false,
      saving: false, uploading:false,
      dictionaryLoadFailed: false,
      form: emptyForm(),
      sales: salesDraft(),
      owners: [],
      options: { industries: [], scales: [], natures: [], sources: [], taxpayers: [], statuses: cooperationStatuses },
      rules: {
        name: [{ required: true, whitespace: true, message: '请输入公司名称', trigger: 'blur' }]
      }
    }
  },
  mounted() {
    this.loadOwners()
    this.loadDictionaries()
    if (this.isUpdate && this.updateRow.id) {
      this.loadCustomer(this.updateRow.id)
    } else {
      if (this.copySourceId) this.loadCustomer(this.copySourceId)
    }
  },
  methods: {
    hasOption(key, value) { return (this.options[key] || []).some(item => item.value === value) },
    async loadDictionaries() {
      try {
        this.options = { ...this.options, ...await loadCustomerDictionaries() }
      } catch (error) {
        this.dictionaryLoadFailed = true
        this.$message.error(error.message || '客户分类选项加载失败，请刷新后重试')
      }
    },
    loadOwners() {
      listCustomerOwners({}).then(res => {
        this.owners = res.data || []
        if (this.isUpdate || this.form.ownerUserId) return
        const current = this.owners.find(owner => String(owner.userId) === String(this.$store.getters.userInfo?.userId))
        if (current) {
          this.form.ownerUserId = current.userId
        }
      })
    },
    loadCustomer(id) {
      this.loading = true
      this.loadFailed = false
      return getCustomer(id)
        .then(res => {
          const source = res.data
          if (!source?.id) throw new Error('无法读取客户档案，请关闭后重试')
          const copying = this.copySourceId && !this.isUpdate
          const data = copying ? { ...copyCustomerForm(source), ownerUserId: this.form.ownerUserId } : source
          this.sales = salesDraft(data)
          this.form = {
            ...emptyForm(),
            ...data,
            sealMerchantUsers: (data.sealMerchantUsers || []).map(contact => ({
              ...contact,
              primaryContact: String(contact.primaryContact || '0'),
              _key: `${contact.id || 'new'}-${Math.random()}`
            })),
            sealMerchantAccounts: data.sealMerchantAccounts || [],
            collaboratorIds: (data.collaborators || []).map(item => item.userId)
          }
        })
        .catch(error => {
          this.loadFailed = true
          this.$message.error(error.message || '读取客户档案失败，请关闭后重试')
        })
        .finally(() => {
          this.loading = false
        })
    },
    addContact() {
      this.form.sealMerchantUsers.push({
        name: '',
        position: '',
        phone: '',
        wechat: '',
        email: '',
        decisionRole: '',
        primaryContact: this.form.sealMerchantUsers.length ? '0' : '1',
        remark: '',
        _key: `new-${Date.now()}-${Math.random()}`
      })
    },
    removeContact(index) {
      this.form.sealMerchantUsers.splice(index, 1)
      if (this.form.sealMerchantUsers.length && !this.form.sealMerchantUsers.some(item => item.primaryContact === '1')) {
        this.form.sealMerchantUsers[0].primaryContact = '1'
      }
    },
    setPrimaryContact(index, checked) {
      this.form.sealMerchantUsers.forEach((item, itemIndex) => {
        item.primaryContact = checked && itemIndex === index ? '1' : '0'
      })
    },
    handleSubmit(followup = false) {
      if (this.loading || this.loadFailed || this.uploading || this.dictionaryLoadFailed || this.saving) return
      this.saving = true
      return new Promise(resolve => this.$refs.form.validate(resolve)).then(async valid => {
        if (!valid) return
        if (!this.form.ownerUserId) return this.$message.warning('请选择业务负责人')
        if (this.form.sealMerchantUsers.some(contact => !contact.name)) {
          this.$message.warning('联系人姓名不能为空')
          return
        }
        await this.ensureModuleContexts(['opportunity'])
        const action = this.isUpdate ? updateCustomer : addCustomer
        const payload = { ...this.form }
        for (const key of [...salesFields, 'pipelineContract', 'pendingWorkflows', 'followups']) delete payload[key]
        const original = salesDraft(this.form)
        const changed = salesFields.some(key => JSON.stringify(original[key] ?? '') !== JSON.stringify(this.sales[key] ?? ''))
        if (this.canMaintainSale && (!this.form.opportunityId || original.opportunityTypes.length) && !this.sales.opportunityTypes.length) return this.$message.warning('请至少选择一种商机类型')
        if (this.canMaintainSale && (!this.form.opportunityId || changed)) {
          payload.sales = { id: this.form.opportunityId || 0 }
          salesFields.forEach(key => { payload.sales[key] = this.sales[key] ?? '' })
        }
        const response = await action(payload)
        const id = Number(response.data || this.form.id)
        this.$message.success(response.salesStatus === 'pendingApproval' ? '客户已保存，商机已提交审批' : '客户商机已保存')
        this.$emit('ok', { id, followup: followup === true })
        this.$emit('close')
      }).catch(error => {
        this.$message.error(error.message || String(error))
      }).finally(() => {
        this.saving = false
      })
    }
  }
}
</script>

<style lang="less" scoped>
.section-gap, .record-summary { margin-top:22px }
.record-summary { background:#f5fafc; padding:16px; border-radius:8px }
::v-deep .ant-form-item { margin-bottom:12px }
::v-deep .ant-form-item-label { white-space:normal; line-height:18px; padding-top:10px }
.form-section title {
  display: block;
}

.form-section-title {
  margin: 4px 0 14px;
  color: #17212b;
  font-weight: 600;
  font-size: 16px;
}

.form-section-head {
  display: flex;
  gap: 12px;
  align-items: flex-start;
  justify-content: space-between;
  margin: 10px 0;
}

.form-section-desc {
  color: #7b8794;
  font-size: 12px;
}

.empty-block {
  margin-bottom: 14px;
  padding: 16px;
  color: #98a2b3;
  background: #fafbfc;
  border: 1px dashed #dfe5ea;
  text-align: center;
}

.contact-row {
  margin-bottom: 10px;
  padding: 10px;
  background: #fafbfc;
  border: 1px solid #edf0f3;
}

.contact-row .ant-row + .ant-row {
  margin-top: 8px;
}

.form-collapse {
  margin-top: 14px;
  background: #fafbfc;
}

.account-row {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr 34px;
  gap: 8px;
  margin-bottom: 8px;
}

:deep(.ant-form-item) { margin-bottom: 12px; }
.sales-section { margin: 16px 0 0; }
.sales-section .form-section-desc { margin-bottom: 16px; }
.form-actions {
  position: sticky;
  bottom: 0;
  z-index: 3;
  background: #fff;
  padding-bottom: 12px;
  display: flex;
  gap: 10px;
  justify-content: flex-end;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid #edf0f3;
}

@media (max-width: 768px) {
  .account-row {
    grid-template-columns: 1fr;
  }
}
</style>
