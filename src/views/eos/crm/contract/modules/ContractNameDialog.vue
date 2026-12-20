<template>
  <a-modal :visible="true" title="修改合同名称" :confirm-loading="saving" :mask-closable="false" :closable="!saving" :cancel-button-props="{props:{disabled:saving}}" @ok="save" @cancel="close">
    <a-alert type="info" show-icon message="只修改展示名称，无需新建合同版本。" description="合同编号及已有业务关联保持不变；历史审批和签署记录保留当时名称。" class="tw-mb-4" />
    <p>合同编号：{{ record.code }}</p>
    <a-form-model ref="form" :model="form" :rules="rules" layout="vertical"><a-form-model-item label="合同名称" prop="name"><a-input v-model="form.name" :max-length="200" :disabled="saving" placeholder="请输入合同名称" @pressEnter="save" /></a-form-model-item></a-form-model>
  </a-modal>
</template>
<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import { renameContract } from '/src/api/eos/crm/contracts.js'

export default {
  name: 'ContractNameDialog',
  mixins: [withModuleContexts({contract:crmModules.contract})],
  props: { record: {type:Object,required:true} },
  data() { return {saving:false,form:{name:this.record.name || ''},rules:{name:[{required:true,whitespace:true,message:'请输入合同名称',trigger:'blur'},{max:200,message:'合同名称最多200字',trigger:'blur'}]}} },
  methods: {
    close() { if(!this.saving)this.$emit('close') },
    async save() {
      if(this.saving)return
      if(!(await this.checkModuleAction({module:'contract',action:'edit',label:'修改合同名称'})))return
      const valid=await new Promise(resolve=>this.$refs.form.validate(resolve))
      if(!valid || this.saving)return
      this.saving=true
      try {
        const response=await renameContract(this.record.id,{name:this.form.name.trim(),originalName:this.record.name,revision:this.record.revision})
        this.$message.success('合同名称已修改')
        this.$emit('success',response.data)
        this.$emit('close')
      } catch(error) {
        // Keep the entered name available for correction or copying after a conflict.
        if(!error.code)this.$message.error(error.message || '修改失败，请重试')
      } finally {this.saving=false}
    }
  }
}
</script>
