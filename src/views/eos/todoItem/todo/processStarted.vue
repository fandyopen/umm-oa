<!-- 我的发起 -->
<template>
  <div>
    <s-search v-if="!simple" placeholder="搜索此列表..." clickTips="搜索姓名、流程名称、审批" @onSearch="onSearch" />
    <!-- 数据表格 -->
    <no-data index v-show="noData" />
    <s-table v-show="!noData" :customRow="rowClick" :class="{ 'process-started-table': simple }" ref="table" size="default" :row-key="row => row.instanceId || row.id" :columns="columns" :data="loadData" />
  </div>
</template>

<script lang="jsx">
import moment from 'moment'
import { findProcessStarted, withdrawStartedProcess } from '/src/api/activiti/process.js'
import { busFlowMap } from '/src/views/eos/config/busUtil.js'

import Ellipsis from '/src/components/Ellipsis/Ellipsis.vue'
import STable from '/src/components/Table/index.jsx'
import SSearch from '/src/components/Form/Search.vue'
import BusDetail from './busDetail.vue'

export default {
  props: {
    // 是否展示简单列
    simple: {
      type: Boolean,
      default: false
    }
  },
  components: {
    STable,
    SSearch
  },
  data() {
    return {
      /* 是否有数据 */
      noData: false,
      savingWithdraw: false,
      rowClick: record => ({
        on: {
          click: () => {
            const { busDetailCompName } = busFlowMap[record.businessType || record.type] || {}
            this.handleDetail(record, busDetailCompName)
          }
        },
        style: {
          cursor: 'pointer'
        }
      }),
      // 查询参数
      queryParam: {
        isAsc: 'desc',
        orderByColumn: 'create_time'
      },
      // 加载数据方法 必须为 Promise 对象
      loadData: param => {
        if (this.simple) {
          param.pageNum = 1
          param.pageSize = 4
        }
        return findProcessStarted(Object.assign({}, param, this.queryParam)).then(res => {
          this.noData = res.total === 0
          return {
            data: res.rows,
            totalCount: this.simple ? 0 : res.total,
            pageNum: param.pageNum,
            pageSize: param.pageSize
          }
        })
      },
      columns: [
        {
          title: '发起时间',
          dataIndex: 'createTime',
          align: 'center',
          width: 200,
          customRender: text => moment(text).format('MM-DD HH:mm')
        },
        {
          title: '流程名称',
          dataIndex: 'processName',
          align: 'center',
          customRender: (_, item) => {
            const { processName } = busFlowMap[item.businessType || item.type] || {}
            return item.form?.applicationForm ? item.form.actionName || item.processName : item.processName || processName || '申请'
          },
          width: 150
        },
        {
          title: '申请内容',
          dataIndex: 'name',
          align: 'center',
          customRender: (text, record) => {
            const { busFieldProp = 'title' } = busFlowMap[record.businessType || record.type] || {}
            return (
              <div class="tw-cursor-pointer">
                <Ellipsis length={80} tooltip>
                  {this._.get(record.form, busFieldProp, record.title || '')}
                </Ellipsis>
              </div>
            )
          }
        },
        {
          title: '申请状态',
          dataIndex: 'form.status',
          width: 130,
          customRender: (value, item) => item.instanceId?.startsWith('auto-') ? '系统自动通过' :
            ({ approved: '已通过', running: '处理中', rejected: '已退回', withdrawn: '已撤回', cancelled: '已撤销' })[item.instanceStatus] ||
            ({ 0: '已通过', 2: '处理中', 3: '已退回', 4: '已结束' })[item.form?.state] || '—'
        },
        {
          title: '操作',
          align: 'center',
          width: 90,
          customRender: (_, record) => !this.simple && record.canWithdraw
            ? <a onClick={event => { event.stopPropagation(); this.confirmWithdraw(record) }}>撤回</a>
            : '—'
        }
      ]
    }
  },
  methods: {
    confirmWithdraw(row) {
      if (this.savingWithdraw || !row.canWithdraw) return
      this.$confirm({
        title: '撤回这笔审批？',
        content: '撤回后当前待办会关闭，原审批记录保留；你可以修改业务内容后重新提交。',
        okText: '撤回',
        cancelText: '取消',
        onOk: () => this.withdraw(row)
      })
    },
    async withdraw(row) {
      if (this.savingWithdraw) return
      this.savingWithdraw = true
      try {
        await withdrawStartedProcess({ instanceId: row.instanceId, reason: '' })
        this.$message.success('审批已撤回')
        this.refresh()
      } catch (error) { this.$message.error(error.message || '撤回失败，请刷新后重试') }
      finally { this.savingWithdraw = false }
    },
    // 点击查看业务表单详细
    handleDetail(row, detailCompName) {
      if (this.isEmpty(detailCompName)) {
        return this.$message.error('请传递详情组件')
      }
      const fd = {
        row: row.form,
        formId: row.formId,
        formKey: row.formKey
      }
      if (!this.isEmpty(row.form?.sealProject) && !this.isEmpty(row.form.sealProject.id)) {
        fd.projectId = row.form.sealProject.id
      }
      // 标记已读
      this.$emit('read')
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: '我的发起详情',
          width: '80%',
          maskClosable: true
        },
        content: {
          template: BusDetail,
          props: {
            ...fd,
            detailCompName: detailCompName,
            todoItem: row,
            isOnlyShowProcess: true
          },
          on: {
            getList: () => {
              this.$emit('refresh')
              this.$emit('close')
            }
          }
        }
      })
    },
    /* 查询按钮 */
    onSearch(data, event) {
      // 映射businessType为英文做条件查询
      let queryAllBusType = null
      for (const key in busFlowMap) {
        const value = busFlowMap[key]
        if (!this.isEmpty(value) && !this.isEmpty(value.processName) && value.processName.indexOf(data) !== -1) {
          queryAllBusType = key
          break
        }
      }
      this.queryParam = { ...this.queryParam, queryAll: data, queryAllBusType }
      this.refresh()
    },
    // 刷新页面
    refresh() {
      this.$refs.table.refresh(true)
    }
  }
}
</script>
<style lang="less">
.process-started-table {
  .s-table {
    .ant-table-tbody {
      tr > td {
        border: none;
        font-size: 14px;
        font-family: Microsoft YaHei;
        font-weight: 400;
        color: #333333;
      }
    }
    .ant-table-thead {
      tr {
        > th {
          background-color: transparent !important;
          color: black;
          border: none;
          font-size: 14px;
          font-family: Microsoft YaHei;
          font-weight: 400;
          color: #333333;
        }
      }
    }
  }
}
</style>
