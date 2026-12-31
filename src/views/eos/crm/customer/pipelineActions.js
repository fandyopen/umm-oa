import { nextAction, stageColors } from './pipeline.js'
import { contractHandoverLocation, contractProjectsLocation } from '/src/utils/projectPortfolio.js'
import BusinessStageForm from '../../business/modules/BusinessStageForm.vue'
import StartSaleForm from './modules/StartSaleForm.vue'
import ContractForm from '../contract/modules/ContractForm.vue'
import ContractDetail from '../contract/modules/ContractDetail.vue'

export const pipelineActions = {
  data: () => ({ stageColors, busyRow: null }),
  methods: {
    guide(record) {
      return nextAction(record, (key, action) => this.canViewModule(key) && (!action || this.canModule(key, action)))
    },
    async runGuide(record, key = this.guide(record).key) {
      if (this.busyRow) return
      this.busyRow = record.id
      try {
        if (key === 'claim') return await this.handleClaim(record)
        if (key === 'detail') return await this.showCustomer(record)
        if (key === 'followup') return await this.openFollowup(record)
        if (['start','reactivate','salesEdit'].includes(key)) {
          const editing = key === 'salesEdit'
          if (!(await this.checkModuleAction({ module: 'opportunity', action: editing ? 'edit' : 'add', label: '维护商机' }))) return
          this.$createAntdModal({
            modalProps: { title: (editing ? '编辑商机信息' : key === 'start' ? '完善商机' : '重新激活') + ' · ' + record.name, width: 980, maskClosable: false, footer: null },
            onOk: () => this.refreshPipeline(),
            content: { template: StartSaleForm, props: { record, editing, reactivate: key === 'reactivate' } }
          })
          return
        }
        if (key === 'advance') {
          if (!(await this.checkModuleAction({ module: 'opportunity', action: 'track', label: '推进商机' }))) return
          this.$createAntdModal({
            modalProps: { title: '推进商机 · ' + record.name, width: 880, centered: true, maskClosable: false, footer: null },
            content: { template: BusinessStageForm, props: { formId: Number(record.opportunityId), closeAfterSave: true }, on: { saveSuccess: () => this.refreshPipeline() } }
          })
          return
        }
        const contract = record.pipelineContract
        if (key === 'handover' || key === 'handovers' || key === 'projects') {
          let target
          if (key === 'projects') {
            target = contractProjectsLocation(this.$store.getters.addRouters, contract.id, contract.projectPerspective)
          } else {
            const action = key === 'handovers' ? 'view' : contract.handoverDraftId ? 'edit' : 'add'
            if (!(await this.checkModuleAction({ module: 'handovers', action, label: '项目交接' }))) return
            target = contractHandoverLocation(this.$store.getters.addRouters, contract.id, contract.handoverDraftId)
            if (target && key === 'handovers') target.query = { contractId: String(contract.id) }
          }
          if (!target || this.$router.resolve(target).route.path === '/404') return this.$message.warning('未找到对应入口，请确认权限')
          await this.$router.push(target)
          this.$emit('close')
          return
        }
        if (key === 'contract') return await this.viewPipelineContract(contract.id)
        if (key !== 'create' || !(await this.checkModuleAction({ module: 'contract', action: 'add', label: '创建合同' }))) return
        this.$createAntdModal({
          modalProps: { title: '创建合同 · ' + record.name, width: 920, maskClosable: false, footer: null },
          content: { template: ContractForm, props: { initial: {
            customerId: Number(record.id), customerName: record.name, opportunityId: record.opportunityId || undefined,
            name: record.name, amount: Number(record.expectedAmount || 0),
            attachment: JSON.stringify((record.contractDrafts || []).map(file => ({name:file.name,url:file.url,fileName:file.url})))
          } } },
          onOk: ({ payload }) => {
            this.refreshPipeline()
            if (payload?.id) this.viewPipelineContract(payload.id)
          }
        })
      } finally { this.busyRow = null }
    },
    async viewPipelineContract(id) {
      if (!(await this.checkModuleAction({ module: 'contract', label: '查看合同' }))) return
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: { title: '合同详情', width: '86%' },
        content: { template: ContractDetail, props: { moduleMeta: this.moduleContexts.contract, contractId: Number(id) }, on: { changed: () => this.refreshPipeline() } }
      })
    }
  }
}
