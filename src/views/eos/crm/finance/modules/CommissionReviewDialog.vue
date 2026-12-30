<template>
  <a-modal visible :width="1040" :footer="null" :mask-closable="false" :closable="!saving" :keyboard="!saving" :title="review.period+' · '+(review.pendingOnly?'批量确认发布':'员工提成核查')" @cancel="$emit('close')">
    <p>截至 {{ review.cutoffDate }}，按项目、账单月份和角色核查。金额单位为元，已回款提成不超过确认总额按净回款比例计算的金额。</p>
    <div class="summary">
      <a-checkbox v-if="editable.length" :checked="all" :indeterminate="!!selected.length && !all" @change="selectAll($event.target.checked)">全选可处理项</a-checkbox>
      <span>已选 {{ selected.length }} 项</span>
      <span>预估提成（待回款） <b>{{ total('reviewEstimated') }}</b></span>
      <span>已回款提成 <b>{{ total('reviewReceived') }}</b></span>
    </div>
    <div class="review-scroll">
      <section v-for="item in pageItems" :key="item.key" class="review-line">
        <div class="heading">
          <a-checkbox v-if="editable.includes(item)" v-model="item.checked" />
          <strong>{{ item.name }} · {{ departmentRoleName(item.side) }}</strong>
          <span>{{ item.projectName }} · {{ item.serviceMonth }} · 账单 #{{ item.statementId }}</span>
          <a-tag v-if="item.suggested" color="orange">推荐人员，请核对归属</a-tag>
          <a-tag :color="reviewColor(item.reviewStatus)">{{ reviewLabel(item.reviewStatus) }}</a-tag>
          <a-tag v-if="item.reviewLocked">已锁定</a-tag>
        </div>
        <div class="facts">
          <span>{{ item.calculation?.commissionBasis==='service_fee'?'服务费／差价':'毛利' }}基数 {{ format(item.commissionBase) }} × {{ item.rate }}% × 个人份额 {{ item.share }}% = {{ combined(item,'system') }} 元</span>
          <span>净回款 {{ format(item.netReceivedAmount) }} / {{ format(item.billAmount) }}（{{ item.receiptPercent }}%）</span>
        </div>
        <div class="amounts">
          <div class="labels"><b>核查依据</b><span>系统计算</span><span>上次发布</span><strong>财务确认</strong></div>
          <div v-for="field in fields" :key="field.key">
            <b>{{ field.label }}</b>
            <span>{{ format(item['system'+field.key]) }}</span>
            <span>{{ format(item['published'+field.key]) }}</span>
            <a-input-number v-if="canAdjust && !item.reviewLocked" v-model="item['review'+field.key]" :aria-label="field.label" :min="0" :max="999999999999.99" :precision="2" :disabled="!item.checked || (field.key==='Estimated'?isFull(item):item.netReceivedAmount<=0)" />
            <strong v-else>{{ format(item['review'+field.key]) }}</strong>
          </div>
          <div>
            <b>提成总额</b>
            <span>{{ combined(item,'system') }}</span>
            <span>{{ combined(item,'published') }}</span>
            <a-input-number v-if="canAdjust && !item.reviewLocked && isPartial(item)" :value="Number(item.reviewEstimated || 0)+Number(item.reviewReceived || 0)" :disabled="!item.checked" :min="0" :max="999999999999.99" :precision="2" aria-label="提成总额" @change="splitTotal(item,$event)" />
            <strong v-else>{{ combined(item,'review') }}</strong>
          </div>
        </div>
        <small v-if="canAdjust && !item.reviewLocked && isPartial(item)" class="facts">部分回款时，修改提成总额可按净回款比例自动拆分两项金额。</small>
        <div class="note">
          <a-input v-if="canAdjust && !item.reviewLocked" v-model="item.reviewReason" :disabled="!item.checked" :max-length="1000" placeholder="核查说明（选填）" />
          <span v-else>{{ item.reviewReason }}</span>
          <small v-if="item.reviewOperator">{{ item.reviewOperatorName || operator(item.reviewOperator) }} · {{ String(item.reviewTime || '').replace('T',' ').slice(0,19) }}</small>
        </div>
      </section>
    </div>
    <a-pagination v-if="items.length>pageSize" v-model="page" :total="items.length" :page-size="pageSize" size="small" />
    <div class="footer">
      <span>保存草稿仅财务可见，确认发布后员工可见。入薪另行提交审批。</span>
      <a-button :disabled="saving" @click="$emit('close')">关闭</a-button>
      <a-button v-if="canAdjust && !review.pendingOnly" :disabled="!selected.length || saving" @click="save(false)">保存草稿</a-button>
      <a-button v-if="canPublish" type="primary" :disabled="!selected.length" :loading="saving" @click="save(true)">确认并发布</a-button>
    </div>
  </a-modal>
</template>
<script>
import { money } from '/src/views/enterprise/hr/hrShared.js'
import { departmentRoleName } from '../departmentRules.js'
import { reviewLabel, reviewColor } from '../commissionMonthly.js'

export default {
  props:{review:{type:Object,required:true},canAdjust:Boolean,canPublish:Boolean,people:Array,saving:Boolean},
  data(){
    const items=this.review.items.map(r=>({...r,checked:!r.reviewLocked && r.reviewStatus!=='published' && (this.canAdjust || this.canPublish)}))
    if(this.canAdjust && !items.some(r=>r.checked)) items.forEach(r=>{r.checked=!r.reviewLocked})
    return {items,page:1,pageSize:6,fields:[{key:'Estimated',label:'预估提成（待回款）'},{key:'Received',label:'已回款提成'}]}
  },
  computed:{
    pageItems(){return this.items.slice((this.page-1)*this.pageSize,this.page*this.pageSize)},
    editable(){return this.items.filter(item=>!item.reviewLocked && (this.canAdjust || this.canPublish && item.reviewStatus!=='published'))},
    selected(){return this.editable.filter(item=>item.checked)},
    all(){return this.selected.length===this.editable.length}
  },
  methods:{
    reviewLabel,reviewColor,departmentRoleName,
    operator(id){return (this.people || []).find(p=>String(p.id)===String(id))?.name || '操作人 #'+id},
    format(n){return n==null?'—':money(n)},
    combined(item,prefix){
      const e=item[prefix+'Estimated'],r=item[prefix+'Received']
      return e==null || r==null?'—':money(Number(e)+Number(r))
    },
    isFull(item){return Number(item.netReceivedAmount)>=Number(item.billAmount)},
    isPartial(item){return item.netReceivedAmount>0 && !this.isFull(item)},
    splitTotal(item,value){
      if(value==null || value==='' || !Number.isFinite(Number(value)))return
      const cents=Math.round(value*100)
      const paid=Math.round(cents*Math.round(item.netReceivedAmount*100)/Math.round(item.billAmount*100))
      item.reviewEstimated=(cents-paid)/100
      item.reviewReceived=paid/100
    },
    total(key){return money(this.selected.reduce((sum,item)=>sum+Math.round(Number(item[key] || 0)*100),0)/100)},
    selectAll(checked){this.editable.forEach(item=>{item.checked=checked})},
    save(publish){
      if(this.saving || !this.selected.length || !(publish?this.canPublish:this.canAdjust))return
      for(const item of this.selected){
        const prefix=item.name+' · 账单 #'+item.statementId+'，'
        if([item.reviewEstimated,item.reviewReceived].some(n=>n==null || n==='' || !Number.isFinite(Number(n)) || Number(n)<0))return this.$message.warning(prefix+'请填写两项非负金额')
        if(this.isFull(item) && Number(item.reviewEstimated)!==0)return this.$message.warning(prefix+'已收齐，预估提成应为零')
        if(item.netReceivedAmount<=0 && Number(item.reviewReceived)!==0)return this.$message.warning(prefix+'尚未回款，已回款提成应为零')
      }
      const payload=this.selected.map(({statementId,userId,side,reviewId,reviewSignature,reviewEstimated,reviewReceived,reviewReason})=>
        ({statementId,userId,side,reviewId,reviewSignature,reviewEstimated,reviewReceived,reviewReason}))
      if(!publish)return this.$emit('save',payload,false)
      const next=this.selected.some(item=>Number(item.reviewReceived)>0 || Number(item.reservedAmount)>0)
        ? '发布后请单独提交本月可结算差额，未回款部分暂不入薪。'
        : this.selected.some(item=>Number(item.reviewEstimated)>0)
          ? '待客户回款后，请登记并确认回款，再核查发布并提交已回款部分的审批。'
          : '本次发布不提交审批。'
      this.$antdconfirm({title:'确认发布所选 '+payload.length+' 项提成？',
        content:'预估提成 '+this.total('reviewEstimated')+' 元，已回款提成 '+this.total('reviewReceived')+' 元。发布后对应员工可见。'+next,
        onOk:()=>this.$emit('save',payload,true)})
    }
  }
}
</script>
<style scoped>
.summary,.heading,.facts,.note,.footer{display:flex;align-items:center;gap:8px 18px;flex-wrap:wrap}
.summary{background:#f2f8fa;padding:12px 16px;border-radius:6px}
.summary b{color:var(--umm-primary,#087a71);font-size:17px;font-variant-numeric:tabular-nums}
.review-scroll{max-height:51vh;overflow:auto}
.review-line{padding:16px 8px;border-bottom:1px solid #e1e7ec}
.heading{gap:6px 10px}
.facts,.note,.footer span{color:#64748b;font-size:13px}
.facts{margin:6px 0 12px}
.amounts{display:grid;grid-template-columns:1fr repeat(3,minmax(145px,1.6fr));background:#f8fafc;min-width:540px;padding:8px 16px;gap:12px}
.amounts>div{display:grid;grid-template-rows:repeat(3,26px) 36px;text-align:right;align-items:center;font-variant-numeric:tabular-nums}
.amounts .labels{text-align:left}
.amounts .ant-input-number{width:100%}
.amounts /deep/ input{text-align:right;padding-right:25px}
.note{margin-top:10px}.note .ant-input{flex:1;min-width:200px}
.footer{margin-top:16px;justify-content:flex-end;gap:8px}.footer span{margin-right:auto}
</style>
