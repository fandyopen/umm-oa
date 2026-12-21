<template>
  <div>
    <create-data-form ref="createDataForm" :statusOptions="statusOptions" :dictType="dictType" @ok="getList" />
    <a-alert v-if="dictType === 'CommissionRules'" type="info" show-icon message="各部门提成规则：新增、修改和删除都在这里维护。删除后不能新选，已保存的项目及账单快照仍保留；删除的编码不能重复使用。" class="tw-mb-3" />
    <a-alert v-else-if="dictType === 'crm_contract_service_type'" type="info" show-icon message="合同服务类型仅用于分类，可新增、改名、排序、停用和删除；已使用的分类可先选择替代分类再删除，历史审批和签署记录保留。" class="tw-mb-3" />
    <a-alert v-else-if="managedBusinessDictionary" type="info" show-icon message="此业务字典编码固定，可修改显示名称、排序和启停状态；已有业务记录引用的选项不能删除。" class="tw-mb-3" />
    <a-card :bordered="false" :style="{ background: 'rgb(190, 200, 200)' }">
      <div class="table-operations">
        <a-button type="primary" size="small" @click="$refs.createDataForm.handleAdd()" v-hasPermi="['system:dict:add']" ghost> <a-icon type="plus" />新增 </a-button>
        <a-button type="danger" :disabled="multiple" @click="handleDelete" size="small" v-hasPermi="['system:dict:remove']" ghost> <a-icon type="delete" />删除 </a-button>
        <a-button type="dashed" shape="circle" :loading="loading" class="tw-float-right" icon="reload" size="small" @click="getList" />
      </div>
      <a-table :loading="loading" rowKey="dictCode" size="small" :columns="columns" :data-source="list" :row-selection="rowSelection" :pagination="{current:queryParam.pageNum,pageSize:queryParam.pageSize,total,showSizeChanger:true,showTotal:n=>`共 ${n} 条`}" @change="page => changeSize(page.current,page.pageSize)">
        <span slot="status" slot-scope="text, record">
          {{ statusFormat(record) }}
        </span>
        <span slot="createTime" slot-scope="text, record">
          {{ parseTime(record.createTime) }}
        </span>
        <span slot="operation" slot-scope="text, record">
          <a @click="$refs.createDataForm.handleUpdate(record)" v-hasPermi="['system:dict:edit']"> <a-icon type="edit" />修改 </a>
          <template><a-divider type="vertical" />
          <a @click="handleDelete(record)" v-hasPermi="['system:dict:remove']"> <a-icon type="delete" />删除 </a></template>
        </span>
      </a-table>
    </a-card>
    <a-modal :visible="!!replacement" title="替换分类并删除选项" :confirm-loading="replacing" :ok-button-props="{props:{disabled:!replacementValue}}" @cancel="closeReplacement" @ok="confirmReplacement"><template v-if="replacement"><a-alert type="warning" show-icon :message="`“${replacement.dictLabel}”已有 ${replacement.references} 处合同或历史版本引用。`" description="仅替换当前合同的分类，不改变服务设置、金额和审批状态；历史审批及签署快照保留原分类名称。也可以取消后将原选项设为停用。" class="tw-mb-4" /><a-select v-model="replacementValue" placeholder="请选择启用的替代分类" class="tw-w-full"><a-select-option v-for="option in replacement.options" :key="option.dictValue" :value="option.dictValue">{{ option.dictLabel }}</a-select-option></a-select><p v-if="!replacement.options.length" class="tw-mt-3">暂无可用替代分类，请先新增分类，或停用原选项。</p></template></a-modal>
  </div>
</template>

<script>
import { listData, delData, exportData, getDataUsage, replaceData } from '/src/api/system/dict/data.js'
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
      replacement:null,replacementValue:undefined,replacing:false,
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
        getCheckboxProps: () => ({ disabled: false })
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
      }).finally(() => { this.loading = false })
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
    async handleDelete(row = {}) {
      var that = this
      const dictCodes = row.dictCode || this.ids
      if(this.dictType==='crm_contract_service_type'){
        const ids=Array.isArray(dictCodes)?dictCodes:[dictCodes]
        const usages=await Promise.all(ids.map(id=>getDataUsage(id)))
        const used=usages.findIndex(response=>Number(response.data.references)>0)
        if(used>=0){
          if(ids.length>1)return this.$message.warning('选中包含已使用分类，请逐项选择替代分类后删除。')
          const source=this.list.find(item=>Number(item.dictCode)===Number(ids[0])) || row
          this.replacement={...source,...usages[used].data};this.replacementValue=undefined;return
        }
      }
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
    closeReplacement(){if(!this.replacing)this.replacement=null},
    async confirmReplacement(){
      if(!this.replacement || !this.replacementValue || this.replacing)return
      this.replacing=true
      try{await replaceData(this.replacement.dictCode,this.replacementValue);this.replacement=null;this.onSelectChange([],[]);this.getList();this.$message.success('已替换合同分类并删除原选项')}finally{this.replacing=false}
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
