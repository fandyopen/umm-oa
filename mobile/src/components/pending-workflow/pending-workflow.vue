<template>
  <view v-if="lines.length" class="pending-workflow"><view v-for="line in lines" :key="line.key" :class="{ issue: line.issue }"><text v-if="line.node">{{ line.node }} · </text>{{ line.label }}{{ line.text }}</view></view>
</template>
<script>
import { pendingWorkflowLines } from '../../../../src/utils/pendingWorkflow.js'
export default { name: 'PendingWorkflow', props: { record: { type: Object, default: () => ({}) } }, computed: { lines() { return pendingWorkflowLines(this.record) } } }
</script>
<style scoped>.pending-workflow{margin-top:6px;color:#687684;font-size:12px;line-height:1.6;white-space:normal;overflow-wrap:anywhere}.issue{color:#d46b08}</style>
