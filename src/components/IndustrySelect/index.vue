<template>
  <a-select :value="value" :allow-clear="allowClear" :disabled="disabled" :placeholder="placeholder" :size="size" show-search option-filter-prop="children" class="app-control-full" @change="handleChange">
    <a-select-option v-if="value && !hasCurrentValue" :value="value" disabled>{{ value }}（历史选项）</a-select-option>
    <a-select-option v-for="industry in industries" :key="industry.value" :value="industry.value">
      {{ industry.label }}
    </a-select-option>
  </a-select>
</template>

<script>
import { getDicts } from '/src/api/system/dict/data.js'
import { dictionaryOptions } from '/src/utils/dictionaryOptions.js'

export default {
  name: 'IndustrySelect',
  props: {
    value: { type: String, default: undefined },
    placeholder: { type: String, default: '请选择行业' },
    allowClear: { type: Boolean, default: true },
    disabled: { type: Boolean, default: false },
    size: { type: String, default: 'default' }
  },
  data() { return { industries: [] } },
  computed: { hasCurrentValue() { return this.industries.some(option => option.value === this.value) } },
  async mounted() {
    try {
      const response = await getDicts('crm_customer_industry')
      this.industries = dictionaryOptions(response.data)
    } catch (_) {
      this.$message.error('行业选项加载失败，请刷新后重试')
    }
  },
  methods: {
    handleChange(value) {
      this.$emit('input', value)
      this.$emit('change', value)
    }
  }
}
</script>
