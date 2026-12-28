<template>
  <div class="reminder-recipients">
    <div class="reminder-switch"><span>{{ label }}</span><a-switch v-if="!alwaysEnabled" :checked="!!value.enabled" @change="change('enabled', $event)" /></div>
    <template v-if="value.enabled || alwaysEnabled">
      <a-alert v-if="error" type="error" show-icon :message="error"><a slot="description" @click="load">重新加载可选人员</a></a-alert>
      <label>业务关联人员（可多选）</label>
      <a-select mode="multiple" :value="value.recipientFields || []" :loading="loading" placeholder="选择业务关联人员" @change="change('recipientFields', $event)"><a-select-option v-for="field in fields" :key="field.value" :value="field.value">{{ linkedProjects && field.value==='managerUserId' ? '关联项目负责人（可能多人）' : field.label }}</a-select-option></a-select>
      <label>指定成员（可多选）</label>
      <a-select mode="multiple" show-search option-filter-prop="children" :value="value.userIds || []" :loading="loading" placeholder="选择具体成员" @change="change('userIds', $event)"><a-select-option v-for="user in options.users" :key="user.id" :value="user.id">{{ user.department || '公司' }} / {{ user.name }}</a-select-option></a-select>
      <template v-if="roles">
        <label>指定角色（可多选）</label>
        <a-select mode="multiple" show-search option-filter-prop="children" :value="value.roleIds || []" :loading="rolesLoading" placeholder="抄送给角色下的所有成员" @change="change('roleIds', $event)">
          <a-select-option v-for="role in roles" :key="role.roleId" :value="role.roleId">{{ role.roleName }}</a-select-option>
        </a-select>
        <p class="reminder-hint">抄送给业务关联人员、指定成员和发送时所选角色下的全部有效成员。每人只收一份，可在「待办 → 抄送我的」查阅。</p>
      </template>
      <p v-else class="reminder-hint">关联人员跟随业务负责人变更，指定成员按所选人员提醒。同一人重复选中，只提醒一次。</p>
    </template>
  </div>
</template>
<script>
import { getReminderOptions } from '/src/api/workflow/reminders.js'
export default {
  name: 'ReminderRecipients',
  props: {
    value: { type: Object, default: () => ({ enabled: false }) },
    label: { type: String, default: '发送业务提醒' },
    eventKey: { type: String, default: '' },
    linkedProjects: Boolean,
    alwaysEnabled: Boolean,
    roles: { type: Array, default: null },
    rolesLoading: Boolean
  },
  data: () => ({ loading: false, error: '', options: { fields: [], users: [] } }),
  created() { this.load() },
  computed: { fields() { const allowed=this.options.eventFields?.[this.eventKey];return allowed?this.options.fields.filter(field=>allowed.includes(field.value)):this.options.fields } },
  methods: {
    change(key, value) { this.$emit('input', { ...this.value, [key]: value, ...(this.alwaysEnabled ? { enabled: true } : {}) }) },
    async load() { this.loading = true; this.error = ''; try { const response = await getReminderOptions(); this.options = response.data } catch (error) { this.error = error.message || '提醒人员加载失败' } finally { this.loading = false } }
  }
}
</script>
<style scoped>
.reminder-recipients{margin:18px 0;padding-top:14px;border-top:1px solid var(--umm-border-color,#e5e6eb)}.reminder-switch{display:flex;align-items:center;justify-content:space-between;gap:12px}.reminder-recipients label{display:block;margin:14px 0 6px;font-size:12px}.reminder-recipients .ant-select{width:100%}.reminder-hint{font-size:12px;line-height:1.6;color:var(--umm-text-secondary,#86909c);margin:10px 0}
</style>
