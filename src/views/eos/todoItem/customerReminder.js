import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import { hrModules } from './hrReminder.js'
import request from '/src/utils/axios/request.js'
import BusDetail from './todo/busDetail.vue'
import ProjectTaskHandover from '/src/views/workflow/ProjectTaskHandover.vue'
import { handoverHandlingLocation } from '/src/utils/handoverWorkflow.js'
import { projectSpaceLocation } from '/src/utils/projectPortfolio.js'

export const CUSTOMER_FOLLOWUP_TODO = 'crmCustomerFollowup'
export const OPPORTUNITY_FOLLOWUP_TODO = 'crmOpportunityFollowup'

export default {
  mixins: [withModuleContexts({ customer: crmModules.customer, opportunity: crmModules.opportunity, handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' }, myProjects: { component: 'eos/recruitment/myProjects/index', label: '我的项目' }, delivery: { component: 'eos/delivery/projects/index', label: '项目总览' }, ...hrModules })],
  methods: {
    async openConfiguredBusinessNotice(row) {
      const {data}=await request({url:`/workflow/business-notices/${row.id}/read`,method:'post'})
      if (data.handover) {
        this.$createAntdDrawer({
          drawerProps: { title: data.title || '业务提醒', width: 'min(1100px,96vw)' },
          content: { template: ProjectTaskHandover, props: { sheet: data.handover, notice: data } }
        })
      } else {
        this.$info({title:data.title||'业务提醒',content:data.message||'相关业务已更新，请按权限查看。',okText:data.link?.path?'查看关联业务':'知道了',onOk:()=>data.link?.path?this.$router.push(data.link).catch(error=>{if(error.name!=='NavigationDuplicated')this.$message.warning('当前账号无法打开该业务，请检查页面权限')}):undefined})
      }
      this.$emit('read');if(this.refresh)this.refresh()
    },
    async openProjectLaunchReminder(row) {
      const id=Number(row.businessId)
      if(!Number.isSafeInteger(id)||id<=0)return this.$message.warning('项目编号无效，请刷新待办')
      await this.$router.push(projectSpaceLocation(id,'delivery','overview')).catch(error=>{if(error.name!=='NavigationDuplicated')throw error})
      this.$emit('read')
    },
    async openWorkflowExecution(row) {
      const { data: task } = await request({ url: `/workflow/executions/${row.id}`, method: 'get' })
      this.$createAntdDrawer({ drawerProps: { title: '业务执行', width: 'min(1200px,96vw)' }, content: { template: BusDetail, props: { todoItem: task, row: task.form || {}, detailCompName: task.businessType === 'lowcode' ? 'LowCodeTodoDetail' : 'WorkflowActionTodoDetail', isOnlyShowProcess: true }, on: { getList: () => { if (this.refresh) this.refresh() }, close: () => this.$emit('close') } } })
    },
    async openHandoverHandling(row) {
      if (!(await this.checkModuleAction({ module: 'handovers', label: '办理项目交接' }))) return
      return this.$router.push(handoverHandlingLocation(row))
    },
    async openWorkflowNotice(row) {
      const { data: task } = await request({ url: `/workflow/notices/${row.id}/read`, method: 'post' })
      this.$createAntdDrawer({ drawerProps: { title: '业务提醒', width: 'min(1200px,96vw)' }, content: { template: BusDetail, props: { todoItem: task, row: task.form || {}, detailCompName: 'WorkflowActionTodoDetail', isOnlyShowProcess: true } } })
      this.$emit('read')
      if (this.refresh) this.refresh()
    },
    async openProjectSetupReminder(row, create = true) {
      const contractId = Number(row.businessId)
      if (!Number.isSafeInteger(contractId) || contractId <= 0) return this.$message.warning('合同编号无效，请刷新待办')
      if (!(await this.checkModuleAction({ module: 'handovers', action: create ? 'add' : 'view', label: create ? '填写项目交接单' : '查看项目交接单' }))) return
      this.$emit('read')
      await this.$router.push({ path: '/delivery/handovers', query: { ...(create ? { create: '1' } : {}), contractId: String(contractId) } })
    },
    async openDeliveryReminder(row) {
      const id = Number(row.businessId)
      if (!Number.isSafeInteger(id) || id <= 0) return this.$message.warning('项目编号无效，请刷新待办')
      await this.ensureModuleContexts(['myProjects','delivery'])
      const personal = row.businessType === 'deliveryProject' && this.canViewModule('myProjects')
      if (!(await this.checkModuleAction({ module: personal ? 'myProjects' : 'delivery', label: '查看待接单项目' }))) return
      this.$emit('read')
      await this.$router.push({ path: personal ? '/delivery/my-projects' : '/delivery/projects', query: { projectId: String(id),...(/project-payroll-/.test(String(row.taskId||''))?{tab:'people'}:/project-handover-/.test(String(row.taskId||''))?{tab:'handover'}:{}) } }).catch(() => {})
    },
    async openOpportunityReminder(row) {
      const businessId = Number(row.form?.businessId || row.businessId)
      if (!Number.isSafeInteger(businessId) || businessId <= 0) {
        this.$message.warning('待办关联商机无效，请刷新列表')
        return
      }
      if (!(await this.checkModuleAction({ module: 'opportunity', label: '查看待跟进商机' }))) return
      this.$emit('read')
      const query = { businessId: String(businessId), source: 'followupReminder' }
      if (this.$route.path === '/crm/opportunities' && this.$route.query.businessId === query.businessId) return
      await this.$router.push({ path: '/crm/opportunities', query })
    },
    async openCustomerReminder(row) {
      const customerId = Number(row.form?.customerId || row.businessId)
      if (!Number.isSafeInteger(customerId) || customerId <= 0) {
        this.$message.warning('待办关联客户无效，请刷新列表')
        return
      }
      if (!(await this.checkModuleAction({ module: 'customer', label: '查看待跟进客户' }))) return
      this.$emit('read')
      const query = { customerId: String(customerId), source: 'followupReminder' }
      if (this.$route.path === '/crm/customers' && this.$route.query.customerId === query.customerId) return
      await this.$router.push({ path: '/crm/customers', query })
    }
  }
}
