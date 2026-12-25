<template>
  <div>
    <a-alert type="info" show-icon class="tw-mb-4" message="基础提成方案供全公司项目选用。" description="设置方案名称、项目净利润公式和提成比例；项目选用后按客户账单核定毛利及提成基数计算。应发业务提成对应销售提成，方案改名不影响公式，已核定月份保留原快照。" />
    <div class="base-toolbar"><a-button v-if="canManage" type="primary" icon="plus" @click="open()">新增基础提成方案</a-button><a-input-search v-model="keyword" allow-clear placeholder="搜索方案名称" style="width:280px" /><a-select v-model="status" allow-clear placeholder="全部状态" style="width:130px"><a-select-option value="0">启用</a-select-option><a-select-option value="1">停用</a-select-option></a-select><a-button icon="reload" :loading="loading" @click="load">刷新</a-button></div>
    <a-alert v-if="error" type="error" show-icon :message="error" class="tw-mb-4" />
    <a-table :data-source="rows" :loading="loading" row-key="id" :pagination="{pageSize:10}" :scroll="{x:1450}">
      <a-table-column title="基础方案名称" data-index="name" :width="240" />
      <a-table-column title="项目净利润公式" :width="410"><template slot-scope="_,r"><a-tag>{{ profitDefinition(r.config)?.label || '待配置' }}</a-tag><div>{{ profitDefinition(r.config)?'项目净利润＝'+profitDefinition(r.config).formula:'请修改方案选择净利润公式类型' }}</div></template></a-table-column>
      <a-table-column v-for="f in rateFields" :key="f[0]" :title="f[1]" :width="120"><template slot-scope="_,r">{{ r.config[f[0]] }}%</template></a-table-column>
      <a-table-column title="状态" :width="100"><template slot-scope="_,r"><a-tag :color="r.status==='0'?'green':'default'">{{ r.status==='0'?'启用':'停用' }}</a-tag></template></a-table-column>
      <a-table-column title="更新时间" :width="170"><template slot-scope="_,r">{{ r.updateTime ? String(r.updateTime).replace('T',' ').slice(0,19) : '—' }}</template></a-table-column>
      <a-table-column v-if="canManage" title="操作" fixed="right" :width="90"><template slot-scope="_,r"><a @click="open(r)">修改</a></template></a-table-column>
    </a-table>
    <a-modal v-model="visible" :title="form.id?'修改基础提成方案':'新增基础提成方案'" width="min(680px,96vw)" :confirm-loading="saving" :mask-closable="!saving" :closable="!saving" @ok="save">
      <a-form-model layout="vertical"><a-form-model-item label="方案名称" required><a-input v-model="form.name" :max-length="100" placeholder="例如：常规项目提成方案" /></a-form-model-item><commission-rule-fields v-model="form.config" /><a-form-model-item label="状态"><a-radio-group v-model="form.status"><a-radio value="0">启用</a-radio><a-radio value="1">停用</a-radio></a-radio-group></a-form-model-item></a-form-model>
    </a-modal>
  </div>
</template>
<script>
import { commission } from '/src/api/eos/crm/commission.js'
import CommissionRuleFields from './CommissionRuleFields.vue'
import { defaultDepartmentRule, fourDepartmentRates, netProfitDefinition } from '../departmentRules.js'
export default {
  components:{CommissionRuleFields},props:{canManage:Boolean},
  data:()=>({items:[],keyword:'',status:undefined,loading:false,error:'',visible:false,saving:false,form:{config:defaultDepartmentRule()},rateFields:[['salesRate','销售比例'],['pmRate','PM比例'],['commercialRate','商务比例'],['backofficeRate','中后台比例']]}),
  computed:{rows(){const search=this.keyword.trim().toLowerCase();return this.items.filter(r=>(!search||r.name.toLowerCase().includes(search))&&(!this.status||r.status===this.status))}},
  mounted(){this.load()},
  methods:{
    profitDefinition:netProfitDefinition,
    async load(){this.loading=true;this.error='';try{this.items=(await commission('/department/base-schemes')).data || []}catch(e){this.error=e.message || '基础提成方案加载失败，请重试';this.items=[]}finally{this.loading=false}},
    open(row){if(!this.canManage)return;this.form=row?{id:row.id,name:row.name,status:row.status,revision:row.revision,config:fourDepartmentRates(row.config)}:{name:'',status:'0',config:defaultDepartmentRule()};this.visible=true},
    async save(){if(this.saving||!this.canManage)return;if(!this.form.name?.trim())return this.$message.warning('请填写方案名称');if(!netProfitDefinition(this.form.config))return this.$message.warning('请选择项目净利润公式类型');const values=this.rateFields.map(f=>this.form.config[f[0]]);if(values.some(v=>v==null||!Number.isFinite(Number(v))||Number(v)<0||Number(v)>100))return this.$message.warning('请填写0至100之间的四个比例，不参与时填0');if(values.reduce((sum,v)=>sum+Math.round(Number(v)*10000),0)>1000000)return this.$message.warning('四个比例合计不能超过100%')
      this.saving=true;try{await commission('/department/base-schemes'+(this.form.id?'/'+this.form.id:''),this.form.id?'put':'post',{...this.form,name:this.form.name.trim()});this.visible=false;await this.load();this.$emit('changed');this.$message.success('基础提成方案已保存，可在项目中选用')}finally{this.saving=false}}
  }
}
</script>
<style scoped>.base-toolbar{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin-bottom:18px}</style>
