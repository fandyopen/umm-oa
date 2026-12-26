<template>
  <a-modal
    :visible="visible"
    :title="schema.title || schema.name"
    :width="1000"
    :confirm-loading="busy"
    :ok-text="previewed ? '确认导入' : '校验并预览'"
    :ok-button-props="{ props: { disabled: !raw.length || !!errors.length } }"
    @ok="submit"
    @cancel="$emit('close')"
    destroy-on-close
  >
    <a-alert v-if="catalog.error" type="error" :message="catalog.error" class="tw-mb-4"><a-button slot="description" size="small" @click="loadCatalog">重试加载模板</a-button></a-alert>
    <a-alert v-if="schema.note" :message="schema.note" type="info" show-icon class="tw-mb-4" />
    <a-alert v-if="type==='employee'" message="公司直属成员不挂具体部门：部门列填写“公司直属”，也支持“公司直属成员／公司直属人员／公司直属员工”。其他员工请填写当前部门名称；导入不会调整员工的部门归属。" type="info" show-icon class="tw-mb-4" />
    <a-alert v-if="salaryImportNotice" :message="salaryImportNotice" type="warning" show-icon class="tw-mb-4" />
    <a-alert v-if="notice" :message="notice" type="info" show-icon class="tw-mb-4" />
    <div class="excel-tools">
      <a-button icon="download" :loading="catalog.loading" :disabled="!catalog.ready" @click="download">下载模板</a-button
      ><a-upload :before-upload="beforeRead" :show-upload-list="false" accept=".xlsx,.xls,.csv"
        ><a-button icon="upload" :disabled="!catalog.ready">{{ ['monthly', 'daily', 'leave'].includes(type) ? '选择钉钉导出表或模板' : '选择导入文件' }}</a-button></a-upload
      ><span>{{ fileName }}</span>
    </div>
    <template v-if="matrix.length">
      <div class="excel-tools">
        <span>工作表</span
        ><a-select v-model="sheetName" class="tw-w-[180px]" @change="selectSheet"
          ><a-select-option v-for="name in sheetNames" :key="name">{{ name }}</a-select-option></a-select
        ><span>表头所在行</span><a-input-number v-model="headerRow" :min="1" :max="Math.min(matrix.length, 100)" @change="remap" />
      </div>
      <div class="excel-mapping">
        <div v-for="f in schema.fields" :key="f.key">
          <label>{{ f.label }}{{ f.required ? ' *' : '' }}</label
          ><a-select v-model="mapping[f.key]" allow-clear show-search class="tw-w-full" @change="resetPreview"
            ><a-select-option v-for="(column, index) in headers" :key="index" :value="String(index)">{{ column || '未命名列' }}（{{ index + 1 }}）</a-select-option
            ><a-select-option v-if="f.type === 'number' && !['batchId', 'revision'].includes(f.key)" value="__ZERO__">该项目未启用，明确按0导入</a-select-option></a-select
          >
        </div>
      </div>
      <a-alert v-if="errors.length" type="error" :message="errors.slice(0, 8).join('；')" class="tw-my-3 tw-mx-0" />
      <a-alert v-if="previewed" type="success" :message="'校验通过，共 ' + rows.length + ' 行。请核对预览后确认导入。'" class="tw-my-3 tw-mx-0" />
      <a-table v-if="previewed" :columns="previewColumns" :data-source="rows" :row-key="(_, index) => index" :pagination="{ pageSize: 8 }" :scroll="{ x: previewTableWidth }" size="small" />
      <div v-if="previewed && rows.some(row => row.changes && Object.keys(row.changes).length)" class="diff">
        <div v-for="(row, index) in rows" :key="index">
          <template v-if="row.changes && Object.keys(row.changes).length"
            ><strong>{{ row.employeeNo }} {{ row.employeeName }}</strong
            ><span v-for="(change, key) in row.changes" :key="key"> {{ fieldLabel(key) }}：{{ change.before }} → {{ change.after }}；</span></template
          >
        </div>
      </div>
    </template>
  </a-modal>
</template>
<script>
import * as XLSX from 'xlsx'
import { templateState, getTemplateSchema, loadTemplateCatalog, suggestColumn, convertCell, normalizeEmploymentStatus, normalizeEmployeeSex, importableRows, exportTemplate } from '/src/views/enterprise/hr/templates.js'
import { loadEmploymentTypes, normalizeEmploymentType } from '/src/views/enterprise/hr/employmentTypes.js'
export default {
  name: 'HrExcelImport',
  props: {
    visible: Boolean,
    notice: { type: String, default: '' },
    type: { type: String, required: true },
    extra: { type: Object, default: () => ({}) },
    previewApi: { type: Function, default: null },
    commitApi: { type: Function, required: true },
    templateRows: { type: Array, default: () => [] }
  },
  data: () => ({ busy: false, matrix: [], sheetNames: [], sheetName: '', headerRow: 1, mapping: {}, raw: [], rows: [], errors: [], previewed: false, fileName: '', fileContent: '', book: null, employmentTypes: [] }),
  computed: {
    schema() {
      return getTemplateSchema(this.type)
    },
    catalog() {
      return templateState
    },
    headers() {
      return (this.matrix[this.headerRow - 1] || []).map(v => String(v || '').trim())
    },
    salaryImportNotice() {
      if (this.type !== 'employee' || !this.raw.length) return ''
      const salaryFields = ['effectiveDate', 'payType', 'baseAmount', 'allowance', 'reason']
      const hasSalaryData = this.raw.some(row => salaryFields.some(key => {
        const column = this.mapping[key]
        return column !== '' && column !== undefined && row[Number(column)] !== '' && row[Number(column)] !== null && row[Number(column)] !== undefined
      }))
      return hasSalaryData
        ? '已填写薪资列：已有标准时沿用原生效日期和计薪方式，更正为待审批草稿；没有标准时暂存工资和补贴，后续完善首次定薪。新成员邀请通过后保存待完善资料，不影响人员导入。'
        : ''
    },
    previewColumns() {
      return this.schema.fields.map(f => ({
        title: f.label,
        dataIndex: f.key,
        width: 150,
        customRender: value => (value === undefined ? '—' : f.key === 'employmentType' ? this.employmentTypes.find(option => option.value === value)?.label || String(value) : String(value))
      }))
    },
    previewTableWidth() {
      return this.previewColumns.length * 182
    }
  },
  created() {
    this.loadCatalog()
  },
  methods: {
    async loadCatalog() {
      try {
        await loadTemplateCatalog()
      } catch (_) {
        /* Shown with retry in the dialog. */
      }
    },
    fieldLabel(key) {
      return this.schema.fields.find(f => f.key === key)?.label || key
    },
    async download() {
      try {
        await exportTemplate(this.type, this.templateRows)
      } catch (error) {
        this.$message.error(error.message || '模板下载失败')
      }
    },
    beforeRead(file) {
      this.read(file)
      return false
    },
    async read(file) {
      if (!templateState.ready) {
        this.$message.warning('请先加载模板字段')
        return false
      }
      if (file.size > 10 * 1024 * 1024) {
        this.$message.warning('文件不能超过10MB')
        return false
      }
      try {
        const bytes = await file.arrayBuffer()
        this.book = XLSX.read(bytes, { type: 'array', raw: true })
        this.sheetNames = this.book.SheetNames.filter(name => name !== '填写说明')
        this.sheetName = this.sheetNames[0]
        this.fileName = file.name
        this.fileContent = await new Promise((resolve, reject) => {
          const reader = new FileReader()
          reader.onload = () => resolve(String(reader.result).split(',')[1])
          reader.onerror = reject
          reader.readAsDataURL(file)
        })
        this.selectSheet()
      } catch (error) {
        this.$message.error('文件读取失败：' + error.message)
      }
      return false
    },
    selectSheet() {
      this.matrix = XLSX.utils.sheet_to_json(this.book.Sheets[this.sheetName], { header: 1, defval: '', raw: true })
      const found = this.matrix.slice(0, 30).findIndex(row => row.some(v => /员工编号|工号|钉钉人员ID/.test(String(v))))
      this.headerRow = found >= 0 ? found + 1 : 1
      this.remap()
    },
    remap() {
      this.mapping = Object.fromEntries(
        this.schema.fields.map(f => {
          const column = suggestColumn(this.headers, f)
          return [f.key, column ? String(this.headers.indexOf(column)) : '']
        })
      )
      this.raw = this.matrix.slice(this.headerRow).filter(row => row.some(v => v !== '' && v !== null))
      this.resetPreview()
    },
    resetPreview() {
      this.previewed = false
      this.errors = []
      this.rows = []
    },
    payload(employmentTypes = []) {
      const rows = []
      const errors = []
      for (let i = 0; i < this.raw.length; i++) {
        const row = {}
        for (const f of this.schema.fields) {
          const column = this.mapping[f.key]
          const value = column === '__ZERO__' ? 0 : column === '' || column === undefined ? '' : this.raw[i][Number(column)]
          try {
            const converted = f.key === 'employmentType'
              ? normalizeEmploymentType(value, employmentTypes)
              : f.key === 'employmentStatus'
                ? normalizeEmploymentStatus(value)
                : f.key === 'sex'
                  ? normalizeEmployeeSex(value)
                : convertCell(value, f)
            if (converted === '' && f.required) errors.push('第' + (this.headerRow + i + 1) + (this.type==='employee' && f.key==='deptName' ? '行部门为空；公司直属成员请填写“公司直属”，其他员工请填写当前部门名称' : '行缺少' + f.label))
            if (converted !== '') row[f.key] = converted
          } catch (error) {
            errors.push('第' + (this.headerRow + i + 1) + '行：' + error.message)
          }
        }
        rows.push(row)
      }
      if (!rows.length || rows.length > 5000) errors.push('每次导入1至5000行')
      this.errors = errors
      return { ...this.extra, rows, fileName: this.fileName, fileContent: this.fileContent }
    },
    async submit() {
      this.busy = true
      try {
        this.employmentTypes = this.type === 'employee' ? await loadEmploymentTypes() : []
        const payload = this.payload(this.employmentTypes)
        if (this.errors.length) return
        if (!this.previewed) {
          const response = this.previewApi ? await this.previewApi(payload) : { data: { rows: payload.rows, errors: [] } }
          this.rows = response.data.rows || []
          this.errors = response.data.errors || []
          this.previewed = !this.errors.length
          return
        }
        const commitPayload = {
          ...payload,
          rows: importableRows(this.schema, payload.rows)
        }
        const response = await this.commitApi(commitPayload)
        const result = response?.data || {}
        this.$message.success(result.invitation?.status === 'pendingApproval'
          ? '已有档案已更新，新成员邀请已提交审批'
          : '导入成功')
        this.$emit('done')
        this.$emit('close')
      } catch (error) {
        this.$message.error(error.message || '校验或导入失败')
      } finally {
        this.busy = false
      }
    }
  }
}
</script>
<style scoped>
.excel-tools {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.excel-mapping {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.excel-mapping label {
  display: block;
  color: #666;
  margin-bottom: 5px;
}
.diff {
  padding: 12px;
  background: #fffbe6;
  max-height: 180px;
  overflow: auto;
}
@media (max-width: 760px) {
  .excel-mapping {
    grid-template-columns: 1fr;
  }
}
</style>
