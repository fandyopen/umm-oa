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
      <div class="form-section-title">客户主档</div>
      <a-row :gutter="16">
        <a-col :xs="24" :md="12">
          <a-form-model-item label="公司名称" prop="name">
            <a-input v-model="form.name" placeholder="请输入公司全称" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="客户编号">
            <a-input v-model="form.serial" placeholder="系统自动生成" disabled />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="行业" prop="industry">
            <industry-select v-model="form.industry" placeholder="请选择客户行业" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="规模">
            <a-select v-model="form.companyScale" allow-clear placeholder="请选择公司规模">
              <a-select-option v-if="form.companyScale && !hasOption('scales', form.companyScale)" :value="form.companyScale" disabled>{{ form.companyScale }}（历史选项）</a-select-option>
              <a-select-option v-for="item in options.scales" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="地区">
            <region-select v-model="form.region" placeholder="请选择客户地区" />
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
          <a-form-model-item label="客户来源">
            <a-select v-model="form.customerSource" allow-clear placeholder="请选择客户来源">
              <a-select-option v-if="form.customerSource && !hasOption('sources', form.customerSource)" :value="form.customerSource" disabled>{{ form.customerSource }}（历史选项）</a-select-option>
              <a-select-option v-for="item in options.sources" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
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
        <a-col :xs="24" :md="12">
          <a-form-model-item label="客户负责人">
            <a-select v-model="form.ownerUserId" show-search :filter-option="false" placeholder="请选择负责人" @search="searchOwners">
              <a-select-option v-for="owner in owners" :key="owner.userId" :value="owner.userId"> {{ owner.nickName }} · {{ owner.deptName || '未分配部门' }} </a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col :span="24">
          <a-form-model-item label="地址" :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }">
            <a-input v-model="form.address" placeholder="请输入客户地址" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="税号">
            <a-input v-model="form.taxNumber" placeholder="用于防止重复建档" />
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12">
          <a-form-model-item label="纳税人类别">
            <a-select v-model="form.taxpayerType" allow-clear>
              <a-select-option v-if="form.taxpayerType && !hasOption('taxpayers', form.taxpayerType)" :value="form.taxpayerType" disabled>{{ form.taxpayerType }}（历史选项）</a-select-option>
              <a-select-option v-for="item in options.taxpayers" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col :span="24">
          <a-form-model-item label="备注" :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }">
            <a-textarea v-model="form.remark" :auto-size="{ minRows: 2, maxRows: 5 }" />
          </a-form-model-item>
        </a-col>
      </a-row>

      <div class="form-section-head">
        <div>
          <div class="form-section-title">联系人</div>
          <div class="form-section-desc">一个客户可以维护多个联系人，决策权限为自由标签。</div>
        </div>
        <a-button size="small" ghost type="primary" icon="plus" @click="addContact">添加联系人</a-button>
      </div>
      <div v-if="!form.sealMerchantUsers.length" class="empty-block">暂无联系人</div>
      <div v-for="(contact, index) in form.sealMerchantUsers" :key="contact._key || index" class="contact-row">
        <a-row :gutter="10">
          <a-col :xs="24" :md="5">
            <a-input v-model="contact.name" placeholder="姓名" />
          </a-col>
          <a-col :xs="24" :md="5">
            <a-input v-model="contact.position" placeholder="职位" />
          </a-col>
          <a-col :xs="24" :md="4">
            <a-input v-model="contact.phone" placeholder="电话" />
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

      <a-collapse :bordered="false" class="form-collapse">
        <a-collapse-panel key="cooperation" header="合作数据">
          <a-row :gutter="16">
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
        <a-button @click="$emit('close')">取消</a-button>
        <a-button type="primary" :loading="saving" :disabled="loading || loadFailed" @click="handleSubmit">保存</a-button>
      </div>
    </a-form-model>
  </a-spin>
</template>

<script>
import { addCustomer, getCustomer, listCustomerOwners, updateCustomer } from '/src/api/eos/crm/index.js'
import IndustrySelect from '/src/components/IndustrySelect/index.vue'
import RegionSelect from '/src/components/RegionSelect/index.vue'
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
    customerSource: '',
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
  const fields = ['name', 'industry', 'companyScale', 'region', 'enterpriseNature', 'customerSource', 'address', 'taxpayerType', 'remark']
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
  components: { IndustrySelect, RegionSelect },
  props: {
    isUpdate: { type: Boolean, default: false },
    updateRow: { type: Object, default: () => ({}) },
    copySourceId: { type: [Number, String], default: null }
  },
  data() {
    return {
      loading: false,
      loadFailed: false,
      saving: false,
      dictionaryLoadFailed: false,
      form: emptyForm(),
      owners: [],
      options: { industries: [], scales: [], natures: [], sources: [], taxpayers: [], statuses: cooperationStatuses },
      rules: {
        name: [{ required: true, message: '请输入公司名称', trigger: 'blur' }],
        industry: [{ required: true, message: '请选择行业', trigger: 'change' }]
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
        this.options = await loadCustomerDictionaries()
      } catch (error) {
        this.dictionaryLoadFailed = true
        this.$message.error(error.message || '客户分类选项加载失败，请刷新后重试')
      }
    },
    loadOwners(keyword = '') {
      listCustomerOwners({ keyword }).then(res => {
        this.owners = res.data || []
        if (!this.form.ownerUserId && this.owners.length) {
          const currentUserId = this.$store.getters.userInfo?.userId
          this.form.ownerUserId = this.owners.find(owner => String(owner.userId) === String(currentUserId))?.userId || this.owners[0].userId
        }
      })
    },
    searchOwners(keyword) {
      this.loadOwners(keyword)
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
    handleSubmit() {
      if (this.loading || this.loadFailed || this.dictionaryLoadFailed || this.saving) return
      this.$refs.form.validate(valid => {
        if (!valid) return
        if (this.form.sealMerchantUsers.some(contact => !contact.name)) {
          this.$message.warning('联系人姓名不能为空')
          return
        }
        this.saving = true
        const action = this.isUpdate ? updateCustomer : addCustomer
        action(this.form)
          .then(() => {
            this.$message.success(this.isUpdate ? '客户已更新' : '客户已建档')
            this.$emit('ok')
            this.$emit('close')
          })
          .catch(error => {
            this.$message.error(error.message || String(error))
          })
          .finally(() => {
            this.saving = false
          })
      })
    }
  }
}
</script>

<style lang="less" scoped>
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

.form-actions {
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
