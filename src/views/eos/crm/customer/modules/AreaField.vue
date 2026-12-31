<template>
  <div>
    <div class="area-options">
      <a-select v-for="(group,i) in choices" :key="i" :value="selected[i]" :placeholder="labels[i]" :aria-label="labels[i]" allow-clear show-search option-filter-prop="children" :disabled="!group.length" @change="value=>change(i,value)">
        <a-select-option v-for="item in group" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
      </a-select>
    </div>
    <small v-if="value && !selected.length">原地区 {{ value }} <a @click="change(0)">清除</a></small>
  </div>
</template>
<script>
// @vant/area-data 2.2.0, MIT. See ../areas.LICENSE
import data from '../areas.json'
const nodes = {}
const areas = []
for (const [level, entries] of [data.province_list, data.city_list, data.county_list].entries()) {
  for (const [value, label] of Object.entries(entries)) {
    const node = { value, label, children:[] }
    nodes[value] = node
    if (!level) areas.push(node)
    else {
      const parent = nodes[value.slice(0, 2 * level).padEnd(6,'0')] || nodes[value.slice(0,2) + '0000']
      if (parent && parent !== node) parent.children.push(node)
    }
  }
}
export default {
  props: { code: String, value: String },
  data: () => ({ labels:['省份','城市','区县'] }),
  computed: {
    selected() {
      if (!this.code || !nodes[this.code]) return []
      return [...new Set([this.code.slice(0,2)+'0000', this.code.endsWith('0000') ? this.code : this.code.slice(0,4)+'00', this.code])].filter(code => nodes[code])
    },
    choices() { return [areas, nodes[this.selected[0]]?.children || [], nodes[this.selected[1]]?.children || []] }
  },
  methods: {
    change(level, code) {
      const path = this.selected.slice(0,level)
      if (code) path.push(code)
      this.$emit('update:code', path[path.length-1] || '')
      this.$emit('input', [...new Set(path.map(key => nodes[key].label))].join(' · '))
    }
  }
}
</script>
<style scoped>
.area-options { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:6px }
.area-options .ant-select { min-width:0; width:100% }
</style>
