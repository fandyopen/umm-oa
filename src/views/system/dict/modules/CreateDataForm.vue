<template>
  <a-drawer :width="form.dictType === 'CommissionRules' ? 'min(680px,96vw)' : '35%'" :label-col="4" :wrapper-col="14" :visible="open" @close="onClose">
    <a-divider orientation="left">
      <b>{{ formTitle }}</b>
    </a-divider>
    <a-form-model ref="form" :model="form" :rules="rules">
      <a-form-model-item v-if="form.dictType!=='CommissionRules'" label="字典类型" prop="dictType">
        <a-input v-model="form.dictType" :disabled="true" />
      </a-form-model-item>
      <a-form-model-item label="数据标签" prop="dictLabel">
        <a-input v-model="form.dictLabel" placeholder="请输入数据标签" />
      </a-form-model-item>
      <a-form-model-item label="数据键值" prop="dictValue">
        <a-input v-model="form.dictValue" :max-length="form.dictType==='crm_contract_service_type'?64:100" :disabled="fixedBusinessValue" :placeholder="customerCategory && form.dictCode === undefined ? '留空时初始使用选项名称作为编码' : '请输入唯一编码（保存后保持稳定）'" />
        <div v-if="fixedBusinessValue" class="field-hint">此选项编码固定，显示名称可以修改。</div>
        <div v-else-if="customerCategory && form.dictCode === undefined" class="field-hint">首次保存后编码固定；后续改名只改变显示名称。</div>
      </a-form-model-item>
      <a-form-model-item label="显示排序" prop="dictSort">
        <a-input-number v-model="form.dictSort" :min="0" class="tw-w-full" />
      </a-form-model-item>
      <a-form-model-item label="状态" prop="status">
        <a-select placeholder="请选择" v-model="form.status">
          <a-select-option v-for="(d, index) in statusOptions" :key="index" :value="d.dictValue">{{ d.dictLabel }}</a-select-option>
        </a-select>
      </a-form-model-item>
      <a-form-model-item v-if="form.dictType!=='CommissionRules'" label="表格回显样式" prop="listClass">
        <a-input v-model="form.listClass" placeholder="请输入表格回显样式" />
      </a-form-model-item>
      <a-form-model-item v-if="form.dictType!=='CommissionRules'" label="样式属性（其他样式扩展）" prop="cssClass">
        <a-input v-model="form.cssClass" placeholder="请输入样式属性（其他样式扩展）" />
      </a-form-model-item>
      <a-form-model-item label="备注" prop="remark">
        <a-input v-model="form.remark" placeholder="请输入内容" type="textarea" allow-clear />
      </a-form-model-item>
      <commission-rule-fields v-if="form.dictType === 'CommissionRules'" v-model="form.commissionConfig" />
      <div class="bottom-control">
        <a-space>
          <a-button type="primary" @click="submitForm"> 保存 </a-button>
          <a-button type="dashed" @click="cancel"> 取消 </a-button>
        </a-space>
      </div>
    </a-form-model>
  </a-drawer>
</template>

<script>
import CommissionRuleFields from '/src/views/eos/crm/finance/modules/CommissionRuleFields.vue'
import { defaultDepartmentRule, fourDepartmentRates } from '/src/views/eos/crm/finance/departmentRules.js'
import { getData, addData, updateData } from '/src/api/system/dict/data.js'

export default {
  name: 'CreateDataForm',
  props: {
    dictType: {
      type: String,
      required: true
    },
    statusOptions: {
      type: Array,
      required: true
    }
  },
  components: { CommissionRuleFields },
  data() {
    return {
      loading: false,
      formTitle: '',
      // 表单参数
      form: {
        dictCode: undefined,
        dictLabel: undefined,
        dictValue: undefined,
        dictSort: 0,
        status: '0',
        remark: undefined
      },
      open: false,
      rules: {
        dictLabel: [{ required: true, message: '数据标签不能为空', trigger: 'blur' }],
        dictValue: [{ required: true, message: '数据键值不能为空', trigger: 'blur' }],
        dictSort: [{ required: true, message: '数据顺序不能为空', trigger: 'blur' }]
      }
    }
  },
  filters: {},
  created() {},
  computed: {
    fixedBusinessValue() {
      return this.form.dictCode !== undefined && ['CommissionRules', 'crm_contract_service_type', 'hr_employment_type', 'crm_customer_industry', 'crm_customer_company_scale', 'crm_customer_enterprise_nature', 'crm_customer_source', 'crm_customer_taxpayer_type'].includes(this.form.dictType)
    },
    customerCategory() {
      return ['crm_customer_industry', 'crm_customer_company_scale', 'crm_customer_enterprise_nature', 'crm_customer_source', 'crm_customer_taxpayer_type'].includes(this.form.dictType)
    }
  },
  watch: {},
  methods: {
    onClose() {
      this.open = false
    },
    // 取消按钮
    cancel() {
      this.open = false
      this.reset()
    },
    // 表单重置
    reset() {
      this.form = {
        dictCode: undefined,
        dictLabel: undefined,
        dictValue: undefined,
        dictSort: 0,
        status: '0',
        remark: undefined
      }
    },
    /** 新增按钮操作 */
    handleAdd() {
      this.reset()
      this.open = true
      this.formTitle = '添加字典数据'
      this.form.dictType = this.dictType
      if(this.dictType === 'CommissionRules') this.$set(this.form,'commissionConfig',defaultDepartmentRule())
    },
    /** 修改按钮操作 */
    handleUpdate(row) {
      this.reset()
      const dictCode = row.dictCode
      getData(dictCode).then(response => {
        this.form = response.data
        if(this.form.dictType==='CommissionRules')this.$set(this.form,'commissionConfig',fourDepartmentRates(this.form.commissionConfig))
        this.open = true
        this.formTitle = '修改字典数据'
      })
    },
    /** 提交按钮 */
    submitForm: function () {
      if (this.customerCategory && this.form.dictCode === undefined && !this.form.dictValue) this.form.dictValue = String(this.form.dictLabel || '').trim()
      return new Promise(resolve => this.$refs.form.validate(resolve)).then(valid => {
        if (valid) {
          if (this.form.dictCode !== undefined) {
            return updateData(this.form).then(response => {
              this.$message.success('修改成功', 3)
              this.open = false
              this.$emit('ok')
            })
          } else {
            return addData(this.form).then(response => {
              this.$message.success('新增成功', 3)
              this.open = false
              this.$emit('ok')
            })
          }
        } else {
          return false
        }
      })
    }
  }
}
</script>
