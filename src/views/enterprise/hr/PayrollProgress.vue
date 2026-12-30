<template>
  <section class="payroll-progress" aria-label="工资办理进度">
    <a-steps :current="progress.current" size="small" :status="progress.tone === 'warning' ? 'error' : 'process'">
      <a-step v-for="step in progress.steps" :key="step" :title="step" />
    </a-steps>
    <div class="progress-info">
      <div class="progress-message" aria-live="polite">
        <span v-if="scope" class="progress-scope">{{ scope }}</span>
        <strong :class="progress.tone">{{ progress.title }}</strong>
        <span>{{ progress.hint }}</span>
      </div>
      <div v-if="$slots.default" class="progress-actions"><slot /></div>
    </div>
  </section>
</template>
<script>
export default {
  name: 'PayrollProgress',
  props: { progress: { type: Object, required: true }, scope: { type: String, default: '' } }
}
</script>
<style scoped>
.payroll-progress {
  margin-bottom: 18px;
  padding: 18px 20px 14px;
  background: #f7fbfb;
  border: 1px solid #e1f1ed;
  border-radius: 8px;
  container-type: inline-size;
}
.progress-info, .progress-message, .progress-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 12px;
}
.progress-info { margin-top: 14px; padding-top: 12px; border-top: 1px solid #e1eeec; }
.progress-message { flex: 1 1 380px; font-size: 13px; line-height: 1.7; color: #56667a; }
.progress-message strong { font-size: 14px; color: #1a3550; }
.progress-message .done { color: #087a60; }
.progress-message .warning { color: #ad5700; }
.progress-scope { color: #22766c; font-weight: 500; }
.progress-actions { gap: 6px; margin-left: auto; }
</style>
<style>
/* Keep these nested selectors outside Vue 2's scoped-style transform. */
@container (max-width: 930px) {
  .payroll-progress .ant-steps-item:not(:first-child) { margin-left: 5px; padding-left: 4px; }
  .payroll-progress .ant-steps-item-title { padding-right: 6px; font-size: 12px; }
  .payroll-progress .ant-steps-item-icon { margin-right: 4px; }
}
@container (max-width: 760px) {
  .payroll-progress .ant-steps { display: grid; grid-template-columns: repeat(auto-fit, minmax(102px, 1fr)); gap: 10px 4px; }
  .payroll-progress .ant-steps-item { margin: 0 !important; padding: 0 !important; }
  .payroll-progress .ant-steps-item-title::after { display: none; }
  .payroll-progress .ant-steps-item-content { min-height: 0; }
}
</style>
