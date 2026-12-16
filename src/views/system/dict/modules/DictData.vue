<template>
  <div>
    <create-data-form ref="createDataForm" :statusOptions="statusOptions" :dictType="dictType" @ok="getList" />
    <a-alert v-if="dictType === 'crm_contract_service_type'" type="info" show-icon message="合同服务类型使用系统固定编码，可修改字典标签（显示名称），不支持新增、删除或修改编码。" class="tw-mb-3" />
    <a-alert v-else-if="managedBusinessDictionary" type="info" show-icon message="此业务字典编码固定，可修改显示名称、排序和启停状态；已有业务记录引用的选项不能删除。" class="tw-mb-3" />
    <a-card :bordered="false" :style="{ background: 'rgb(190, 200, 200)' }">
      <div class="table-operations">
        <a-button v-if="dictType !== 'crm_contract_service_type'" type="primary" size="small" @click="$refs.createDataForm.handleAdd()" v-hasPermi="['system:dict:add']" ghost> <a-icon type="plus" />新增 </a-button>
        <a-button v-if="dictType !== 'crm_contract_service_type'" type="danger" :disabled="multiple" @click="handleDelete" size="small" v-hasPermi="['system:dict:remove']" ghost> <a-icon type="delete" />删除 </a-button>
        <a-button type="dashed" shape="circle" :loading="loading" class="tw-float-right" icon="reload" size="small" @click="getList" />
      </div>
      <a-table :loading="loading" rowKey="dictCode" size="small" :columns="columns" :data-source="list" :row-selection="rowSelection" :pagination="false">
        <span slot="status" slot-scope="text, record">
          {{ statusFormat(record) }}
        </span>
        <span slot="createTime" slot-scope="text, record">
          {{ parseTime(record.createTime) }}
        </span>
        <span slot="operation" slot-scope="text, record">
          <a @click="$refs.createDataForm.handleUpdate(record)" v-hasPermi="['system:dict:edit']"> <a-icon type="edit" />修改 </a>
          <template v-if="dictType !== 'crm_contract_service_type'"><a-divider type="vertical" />
          <a @click="handleDelete(record)" v-hasPermi="['system:dict:remove']"> <a-icon type="delete" />删除 </a></template>
        </span>
      </a-table>
    </a-card>
  </div>
</template>

<script>
import { listData, delData, exportData } from '/src/api/system/dict/data.js'
import CreateDataForm from './CreateDataForm.vue'

export default {
  name: 'DictData',
  props: {
    dictType: {
      type: String,
      required: true
    },
    dictId: {
      type: Number,
      required: true
    }
  },
  components: {
    CreateDataForm
  },
  data() {
    return {
      list: [],
      selectedRowKeys: [],
      selectedRows: [],
      // 高级搜索 展开/关闭
      advanced: false,
      // 非单个禁用
      single: true,
      // 非多个禁用
      multiple: true,
      ids: [],
      loading: false,
      total: 0,
      // 状态数据字典
      statusOptions: [],
      queryParam: {
        pageNum: 1,
        pageSize: 10,
        dictName: undefined,
        dictType: undefined,
        status: undefined
      },
      columns: [
        {
          title: '字典编码',
          dataIndex: 'dictCode',
          align: 'center'
        },
        {
          title: '字典标签',
          dataIndex: 'dictLabel',
          ellipsis: true,
          align: 'center'
        },
        {
          title: '字典键值',
          dataIndex: 'dictValue',
          ellipsis: true,
          align: 'center'
        },
        {
          title: '字典排序',
          dataIndex: 'dictSort',
          ellipsis: true,
          align: 'center'
        },
        {
          title: '状态',
          dataIndex: 'status',
          scopedSlots: { customRender: 'status' },
          align: 'center'
        },
        {
          title: '表格回显样式',
          dataIndex: 'listClass',
          align: 'center'
        },
        {
          title: '样式属性（其他样式扩展）',
          dataIndex: 'cssClass',
          align: 'center'
        },
        {
          title: '备注',
          dataIndex: 'remark',
          ellipsis: true,
          align: 'center'
        },
        {
          title: '创建时间',
          dataIndex: 'createTime',
          ellipsis: true,
          scopedSlots: { customRender: 'createTime' },
          align: 'center'
        },
        {
          title: '操作',
          dataIndex: 'operation',
          width: '15%',
          scopedSlots: { customRender: 'operation' },
          align: 'center'
        }
      ]
    }
  },
  filters: {},
  created() {
    this.queryParam.dictType = this.dictType
    this.getList()
    this.getDicts('sys_normal_disable').then(response => {
      this.statusOptions = response.data
    })
  },
  computed: {
    managedBusinessDictionary() {
      return ['hr_employment_type', 'crm_customer_industry', 'crm_customer_company_scale', 'crm_customer_enterprise_nature', 'crm_customer_source', 'crm_customer_taxpayer_type'].includes(this.dictType)
    },
    rowSelection() {
      return {
        selectedRowKeys: this.selectedRowKeys,
        onChange: this.onSelectChange,
        getCheckboxProps: row => ({ disabled: this.dictType === 'crm_contract_service_type' })
      }
    }
  },
  watch: {},
  methods: {
    getList() {
      this.loading = true
      listData(this.queryParam).then(response => {
        this.list = response.rows
        this.total = response.total
        this.loading = false
      })
    },
    // 状态字典翻译
    statusFormat(row) {
      return this.selectDictLabel(this.statusOptions, row.status)
    },
    /** 搜索按钮操作 */
    handleQuery() {
      this.queryParam.pageNum = 1
      this.getList()
    },
    /** 重置按钮操作 */
    resetQuery() {
      this.dateRange = []
      this.queryParam = {
        pageNum: 1,
        pageSize: 10,
        dictName: undefined,
        dictType: undefined,
        status: undefined
      }
      this.handleQuery()
    },
    onShowSizeChange(current, pageSize) {
      this.queryParam.pageSize = pageSize
      this.getList()
    },
    changeSize(current, pageSize) {
      this.queryParam.pageNum = current
      this.queryParam.pageSize = pageSize
      this.getList()
    },
    onSelectChange(selectedRowKeys, selectedRows) {
      this.selectedRowKeys = selectedRowKeys
      this.selectedRows = selectedRows
      this.ids = this.selectedRows.map(item => item.dictCode)
      this.single = selectedRowKeys.length !== 1
      this.multiple = !selectedRowKeys.length
    },
    /** 删除按钮操作 */
    handleDelete(row) {
      var that = this
      const dictCodes = row.dictCode || this.ids
      this.$antdconfirm({
        title: '确认删除所选中数据?',
        content: '当前选中字典编码为' + dictCodes + '的数据',
        onOk() {
          return delData(dictCodes).then(() => {
            that.onSelectChange([], [])
            that.getList()
            that.$message.success('删除成功', 3)
          })
        },
        onCancel() {}
      })
    },
    /** 导出按钮操作 */
    handleExport() {
      var that = this
      this.$antdconfirm({
        title: '是否确认导出?',
        content: '此操作将导出当前条件下所有数据而非选中数据',
        onOk() {
          return exportData(that.queryParam).then(response => {
            that.download(response.msg)
            that.$message.success('导出成功', 3)
          })
        },
        onCancel() {}
      })
    }
  }
}
</script>
