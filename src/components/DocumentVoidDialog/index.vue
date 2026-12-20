<template>
  <a-modal :visible="!!target" title="作废单据与关联影响" width="min(860px,96vw)" :confirm-loading="busy" :ok-button-props="{ props: { disabled: loading || !plan.canVoid || (plan.requiresCascade && !cascade) } }" :ok-text="rebuild ? '作废并生成新草稿' : '确认作废'" :mask-closable="!busy" :closable="!busy" @cancel="close" @ok="submit">
    <a-spin :spinning="loading">
      <a-alert type="warning" show-icon message="旧单据及审批记录保留；已实际开票、收付款或发薪的业务须通过更正处理。" class="notice" />
      <a-table :data-source="plan.entries || []" :pagination="false" :row-key="entry => entry.type + '-' + entry.id" size="small">
        <a-table-column title="单据"><template slot-scope="row">{{ row.title }}<small v-if="row.root">当前单据</small></template></a-table-column>
        <a-table-column title="状态"><template slot-scope="row">{{ statuses[row.status] || row.status }}</template></a-table-column>
        <a-table-column title="检查结果"><template slot-scope="row"><span :class="{ blocked: row.blockedReason }">{{ row.blockedReason || '可作废，历史保留' }}</span></template></a-table-column>
        <a-table-column title="定位" :width="70"><template slot-scope="row"><a @click="locate(row)">查看</a></template></a-table-column>
      </a-table>
      <a-alert v-for="blocked in plan.blockedReasons || []" :key="blocked" type="error" show-icon :message="blocked" class="notice" />
      <template v-if="plan.canVoid">
        <a-checkbox v-if="plan.requiresCascade" v-model="cascade" class="choice">确认一并作废上方尚未实际执行的关联单据</a-checkbox>
        <a-checkbox v-model="rebuild" :disabled="plan.canRebuild === false" class="choice">复制原资料生成新草稿，修改后重新提交</a-checkbox>
        <small v-if="plan.rebuildBlockedReason">{{ plan.rebuildBlockedReason }}</small>
        <label class="reason-label">作废说明（选填）</label><a-textarea v-model="reason" :rows="3" :max-length="1000" placeholder="可补充本次调整说明" />
      </template>
    </a-spin>
  </a-modal>
</template>
<script>
import { previewDocumentVoid, executeDocumentVoid } from '/src/api/documentLifecycle.js'
export default {
  name:'DocumentVoidDialog',
  props:{target:{type:Object,default:null}},
  data:()=>({loading:false,busy:false,plan:{},cascade:false,rebuild:true,reason:'',requestVersion:0,statuses:{draft:'草稿',rejected:'已退回',approving:'审批中',approved:'审批通过',active:'已生效',completed:'已办理',confirmed:'已实际办理',void:'已作废',superseded:'已合并'}}),
  watch:{target:{immediate:true,handler(value){if(value)this.load(value);else this.requestVersion++}}},
  methods:{
    async load(target){const version=++this.requestVersion;this.loading=true;this.plan={};this.cascade=false;this.rebuild=target.rebuild!==false;this.reason='';try{const response=await previewDocumentVoid(target.type,target.id);if(version===this.requestVersion){this.plan=response.data||{};if(this.plan.canRebuild===false)this.rebuild=false}}catch(error){if(version===this.requestVersion)this.$message.error(error.message||'预览失败')}finally{if(version===this.requestVersion)this.loading=false}},
    close(){if(!this.busy)this.$emit('close')},
    locate(row){if(this.busy)return;this.$emit('close');this.$router.push(row.path)},
    async submit(){if(this.busy||!this.plan.canVoid||this.plan.requiresCascade&&!this.cascade)return;this.busy=true;try{const {data}=await executeDocumentVoid(this.target.type,this.target.id,{revision:this.plan.revision,stateToken:this.plan.stateToken,cascade:this.cascade,rebuild:this.rebuild,reason:this.reason});this.$message.success(data.replacementId?'已作废，已生成新的草稿':'单据已作废');this.$emit('done',data);this.$emit('close')}catch(error){this.$message.error(error.message||'作废失败，请重新预览');await this.load(this.target)}finally{this.busy=false}}
  }
}
</script>
<style scoped>
.notice{margin:12px 0}.choice{display:block;margin:16px 0!important}.reason-label{display:block;margin:12px 0 6px}small{display:block;color:#8590a2}.blocked{color:#cf1322}
</style>
