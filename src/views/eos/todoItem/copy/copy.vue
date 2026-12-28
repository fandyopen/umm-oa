<!-- 抄送我的 -->
<template>
  <div>
    <s-search v-if="!simple" placeholder="搜索抄送事项、节点或提醒内容" @onSearch="onSearch" />
    <no-data index v-show="noData" />
    <s-table v-show="!noData" ref="table" rowKey="id" :customRow="rowClick" :class="{ 'copy-table': simple }" :showPagination="!simple" :columns="columns" :data="loadData">
      <template slot="subject" slot-scope="text, record">
        <a :class="{ 'info-unread': !record.isRead }" @click.stop="handleDetail(record)">{{ text || record.title || '查看抄送' }}</a>
      </template>
      <template slot="read" slot-scope="isRead">
        <a-badge :status="isRead ? 'default' : 'processing'" :text="isRead ? '已读' : '未读'" />
      </template>
    </s-table>
  </div>
</template>

<script>
import moment from 'moment'
import { findTaskCopyList, listTodo } from '/src/api/activiti/process.js'
import { busFlowMap } from '/src/views/eos/config/busUtil.js'
import STable from '/src/components/Table/index.jsx'
import SSearch from '/src/components/Form/Search.vue'
import BusDetail from '../todo/busDetail.vue'
import customerReminder from '../customerReminder.js'

export default {
  name: 'Copy',
  mixins: [customerReminder],
  props: { simple: Boolean },
  components: { SSearch, STable },
  data() {
    return {
      noData: false,
      keyword: '',
      columns: [
        { title: '抄送事项', dataIndex: 'subject', scopedSlots: { customRender: 'subject' } },
        { title: '节点提醒', dataIndex: 'title', customRender: (text, record) => text === record.subject ? '流程抄送' : text },
        { title: '抄送时间', dataIndex: 'createTime', width: this.simple ? 120 : 180, customRender: text => text ? moment(text).format(this.simple ? 'MM-DD HH:mm' : 'YYYY-MM-DD HH:mm:ss') : '—' },
        { title: '阅读状态', dataIndex: 'isRead', width: 100, scopedSlots: { customRender: 'read' } }
      ]
    }
  },
  methods: {
    rowClick(record) {
      return { on: { click: () => this.handleDetail(record) }, style: { cursor: 'pointer' } }
    },
    async loadData(params) {
      const { pageNum, pageSize } = this.simple ? { pageNum: 1, pageSize: 4 } : params
      const res = await findTaskCopyList({ pageNum, pageSize, queryAll: this.keyword })
      this.noData = res.total === 0
      return { data: res.rows, totalCount: this.simple ? 0 : res.total, pageNum, pageSize }
    },
    async handleDetail(row) {
      if (row.businessType === 'configuredBusinessNotice' || row.businessType === 'workflowNotice') {
        if (row.businessType === 'configuredBusinessNotice') await this.openConfiguredBusinessNotice(row)
        else await this.openWorkflowNotice(row)
        if (row.status === 'todo') {
          const { total } = await listTodo({ pageNum: 1, pageSize: 1 })
          this.$store.commit('SET_TODOTOTAL', total)
        }
        return
      }
      const detailCompName = busFlowMap[row.businessType]?.busDetailCompName
      if (!detailCompName || !row.form) return this.$info({ title: '抄送详情', content: row.title })
      const fd = {
        row: row.form,
        formId: Number(row.dataId),
        formKey: row.businessType
      }
      if (!this.isEmpty(row.form.sealProject) && !this.isEmpty(row.form.sealProject.id)) {
        fd.projectId = row.form.sealProject.id
      }
      this.$emit('read')
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: '抄送详情',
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
    onSearch(value) {
      this.keyword = (value || '').trim()
      this.refresh(true)
    },
    refresh(resetPage = false) {
      this.$refs.table.refresh(resetPage)
    }
  }
}
</script>

<style lang="less">
.copy-table {
  .s-table {
    .ant-table-tbody {
      tr > td {
        border: none;
        font-size: 14px;
        font-family: Microsoft YaHei;
        font-weight: 400;
        color: #666;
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
