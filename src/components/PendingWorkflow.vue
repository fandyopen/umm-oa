<template>
  <div v-if="lines.length" class="pending-workflow" aria-live="polite">
    <div v-for="line in lines" :key="line.key" :class="{ 'pending-workflow-issue': line.issue }"><span v-if="line.node" class="pending-workflow-node">{{ line.node }} · </span>{{ line.label }}{{ line.text }}</div>
  </div>
</template>
<script>
import { pendingWorkflowLines } from '/src/utils/pendingWorkflow.js'
export default { name: 'PendingWorkflow', props: { record: { type: Object, default: () => ({}) } }, computed: { lines() { return pendingWorkflowLines(this.record) } } }
</script>
<style scoped>
.pending-workflow{margin-top:5px;font-size:12px;line-height:1.6;color:var(--umm-text-secondary,#687684);white-space:normal;overflow-wrap:anywhere;max-width:100%}.pending-workflow-issue{color:#d46b08}.pending-workflow-node{color:var(--umm-text-secondary,#687684)}
</style>
