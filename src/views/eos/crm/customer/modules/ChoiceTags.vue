<template>
  <a-popover v-model="visible" trigger="click" placement="bottomLeft" :get-popup-container="parent">
    <div slot="content" class="choices">
      <div class="choice-head"><strong>{{ title }}</strong><span>{{ multiple ? '可多选' : '单选' }}</span></div>
      <a-input v-if="searchable" v-model="search" placeholder="搜索名称或编码" allow-clear class="tw-mb-3" />
      <div v-for="(items, key) in groups" :key="key" class="choice-line" :class="'group-' + key">
        <b v-if="grouped">{{ key }} 类</b>
        <div class="tags">
          <button v-for="item in items" :key="item.value" type="button" :aria-pressed="selected.includes(item.value)" @click="toggle(item.value)">
            {{ grouped ? item.value + ' ' : '' }}{{ item.label }}
          </button>
        </div>
      </div>
      <div v-if="!Object.keys(groups).length" class="empty">{{ empty }}</div>
      <div class="choice-foot">
        <a @click="clear">清空</a>
        <a-button v-if="multiple" type="primary" size="small" @click="visible = false">完成选择</a-button>
      </div>
    </div>
    <button type="button" :aria-label="title" class="choice-input">
      <span v-if="!selected.length" class="empty">{{ placeholder || '请选择' }}</span>
      <span v-else class="summary">{{ summary }}</span><a-icon type="down" />
    </button>
  </a-popover>
</template>
<script>
export default {
  props: { value: [Array, String], title: String, options: { type: Array, default: () => [] }, multiple: Boolean, grouped: Boolean, searchable: Boolean, placeholder: String, empty: { type: String, default: '暂无匹配选项' } },
  data: () => ({ search: '', visible: false }),
  computed: {
    selected() { return Array.isArray(this.value) ? this.value : this.value ? [this.value] : [] },
    summary() {
      return this.selected.map(code => {
        const option = this.options.find(i => i.value === code)
        return option ? (this.grouped ? code + ' ' : '') + option.label : code + '（历史选项）'
      }).join('、')
    },
    groups() {
      const result = {}
      for (const item of this.options) {
        if (!(item.value + item.label).toLowerCase().includes(this.search.toLowerCase().trim())) continue
        const group = this.grouped ? item.value[0] : 'all'
        if (!result[group]) result[group] = []
        result[group].push(item)
      }
      return result
    }
  },
  methods: {
    parent(el) { return el.closest('.ant-drawer, .ant-modal-wrap') || document.body },
    emit(value) { this.$emit('input', value); this.$emit('change', value) },
    clear() { this.emit(this.multiple ? [] : ''); this.search = ''; this.visible = false },
    toggle(code) {
      if (!this.multiple) { this.emit(code); this.visible = false; this.search = ''; return }
      this.emit(this.selected.includes(code) ? this.selected.filter(c => c !== code) : [...this.selected, code])
    }
  }
}
</script>
<style scoped>
.choice-input { display:flex; align-items:center; justify-content:space-between; width:100%; min-height:32px; padding:4px 11px; border:1px solid #d9d9d9; background:white; border-radius:5px; line-height:1.6; cursor:pointer; text-align:left }
.choice-input:hover { border-color:#12ad9b }
.choice-input i,.empty { color:#a0aab5 }
.choice-input i { font-size:11px; margin-left:6px }
.choices { width:min(600px,78vw); max-height:60vh; overflow:auto; padding:4px }
.choice-head,.choice-foot { display:flex; align-items:center; justify-content:space-between; padding:4px 0 12px; color:#778aa1 }
.choice-head strong { color:#203b60; font-size:16px }
.choice-foot { padding:12px 0 0 }
.choice-line { --tint:#3377bf; --bg:#edf6ff; display:flex; gap:10px; margin:6px 0 10px; color:var(--tint) }
.group-A { --tint:#bc457d; --bg:#fff1f7 }
.group-C { --tint:#16836b; --bg:#e9faf3 }
.group-D { --tint:#b3650b; --bg:#fff5e4 }
.choice-line b { flex:none; padding:6px 0 }
.tags { display:flex; flex-wrap:wrap; gap:7px }
.tags button { border-radius:8px; cursor:pointer; color:var(--tint); background:var(--bg); border:1px solid transparent; padding:5px 11px }
.tags button:hover { border-color:var(--tint) }
.tags button[aria-pressed=true] { background:var(--tint); color:white }
</style>
