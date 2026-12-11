<template>
  <a-card :bordered="false" class="database-backup">
    <div class="heading">
      <div>
        <h2>特殊功能 · 数据库备份与恢复</h2>
        <p>手动创建当前数据库完整备份，并可从备份版本恢复。备份文件保存在后端数据目录，不会暴露为网页静态文件。</p>
      </div>
      <div class="heading-actions">
        <a-button icon="reload" :loading="loading" @click="load">刷新列表</a-button>
        <a-button type="primary" icon="cloud-download" :loading="creating" @click="create">立即备份</a-button>
      </div>
    </div>
    <section v-if="databases.length" class="database-switch">
      <div class="switch-current">
        <span class="switch-label">当前业务数据库</span>
        <strong>{{ currentDatabase || '读取中' }}</strong>
      </div>
      <div class="switch-controls">
        <a-select v-model="targetDatabase" :disabled="switching || loading" class="database-select" aria-label="选择目标数据库">
          <a-select-option v-for="database in databases" :key="database.name" :value="database.name">{{ database.name }} · {{ database.label }}</a-select-option>
        </a-select>
        <a-button icon="swap" :disabled="!targetDatabase || targetDatabase === currentDatabase || switching" :loading="switching" @click="openSwitch">切换数据库</a-button>
      </div>
      <p>切换会备份当前库和目标库、重启服务；业务数据不会互相复制。备份文件仅用于恢复，不是数据库切换目标。</p>
    </section>
    <a-alert type="warning" show-icon :message="'恢复会用所选备份覆盖当前数据库 ' + (currentDatabase || '') + ' 中的全部数据。'" description="恢复前系统会自动生成当前数据库的保护备份。所选备份内容导入当前库，不会切换系统当前连接。请先确认备份版本和时间，恢复期间请避免操作系统业务。" />
    <a-descriptions class="database-meta" bordered size="small" :column="1">
      <a-descriptions-item label="数据库类型">{{ databaseType || '读取中' }}</a-descriptions-item>
      <a-descriptions-item label="当前数据库">{{ currentDatabase || '读取中' }}</a-descriptions-item>
      <a-descriptions-item label="备份目录"><code>{{ backupDirectory || '读取中' }}</code></a-descriptions-item>
    </a-descriptions>
    <div class="restore-panel">
      <div>
        <strong>选择恢复版本</strong>
        <p>从已有备份中选择要恢复的数据库版本。</p>
      </div>
      <a-select v-model="selectedName" show-search option-filter-prop="children" :filter-option="filterBackup" placeholder="按备份名称选择版本" :disabled="!backups.length" class="backup-select">
        <a-select-option v-for="backup in backups" :key="backup.name" :value="backup.name">{{ backup.name }} · {{ formatTime(backup.modifiedAt) }} · {{ formatBytes(backup.size) }}</a-select-option>
      </a-select>
      <a-button type="danger" icon="rollback" :disabled="!selectedName || loading || creating" @click="openRestore">恢复所选版本</a-button>
    </div>
    <a-table size="middle" row-key="name" :columns="columns" :data-source="backups" :loading="loading" :pagination="{ pageSize: 10, showTotal: n => '共 ' + n + ' 个备份' }">
      <template slot="backupName" slot-scope="value"><a @click="selectedName = value">{{ value }}</a></template>
      <template slot="size" slot-scope="value">{{ formatBytes(value) }}</template>
      <template slot="modifiedAt" slot-scope="value">{{ formatTime(value) }}</template>
    </a-table>
    <a-empty v-if="!loading && !backups.length" description="尚无数据库备份。点击“立即备份”创建第一个版本。" />
    <a-alert v-if="result" class="result" type="success" show-icon :message="resultMessage" />
    <a-alert v-if="error" class="result" type="error" show-icon :message="error" />
    <a-modal title="确认恢复数据库" :visible="restoreVisible" :confirm-loading="restoring" :ok-button-props="{ props: { disabled: confirmation !== selectedName } }" ok-text="确认覆盖并恢复" cancel-text="取消" :mask-closable="false" @ok="restore" @cancel="restoreVisible = false">
      <a-alert type="error" show-icon message="当前数据库将被所选备份的全部内容覆盖，此操作无法撤销。" />
      <p class="restore-name">恢复版本：<code>{{ selectedName }}</code></p>
      <p>恢复开始前会自动备份当前数据库，并保留为新的备份版本。</p>
      <a-form-model layout="vertical">
        <a-form-model-item :label="'输入完整备份名称确认恢复：' + selectedName">
          <a-input v-model="confirmation" autocomplete="off" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
    <a-modal title="切换当前数据库" :visible="switchVisible" :confirm-loading="switching" :ok-button-props="{ props: { disabled: switchConfirmation !== targetDatabase || switching } }" ok-text="备份并切换" cancel-text="取消" :mask-closable="false" @ok="switchToTarget" @cancel="switchVisible = false">
      <a-alert type="warning" show-icon :message="'将当前服务从 ' + currentDatabase + ' 切换到 ' + targetDatabase" description="系统会先分别备份当前库和目标库，再切换连接、重启服务并验证迁移。切换不会合并数据库数据。" />
      <p class="restore-name">业务备份仍保存在独立备份列表中；切换数据库不会恢复或复制备份内容。</p>
      <a-form-model layout="vertical">
        <a-form-model-item :label="'输入目标数据库名称确认：' + targetDatabase">
          <a-input v-model="switchConfirmation" autocomplete="off" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
  </a-card>
</template>

<script>
import { listDatabaseBackups, createDatabaseBackup, restoreDatabaseBackup, switchDatabase } from '/src/api/system/databaseBackup.js'

export default {
  name: 'DatabaseBackup',
  data: () => ({
    loading: false,
    creating: false,
    restoring: false,
    switching: false,
    restoreVisible: false,
    switchVisible: false,
    switchConfirmation: '',
    targetDatabase: undefined,
    currentDatabase: '',
    databases: [],
    confirmation: '',
    selectedName: undefined,
    databaseType: '',
    backupDirectory: '',
    backups: [],
    result: null,
    error: '',
    columns: [
      { title: '备份名称', dataIndex: 'name', key: 'name', scopedSlots: { customRender: 'backupName' } },
      { title: '文件大小', dataIndex: 'size', key: 'size', width: 140, scopedSlots: { customRender: 'size' } },
      { title: '备份时间', dataIndex: 'modifiedAt', key: 'modifiedAt', width: 210, scopedSlots: { customRender: 'modifiedAt' } }
    ]
  }),
  computed: {
    resultMessage() {
      if (!this.result) return ''
      if (this.result.databaseSwitched) return `当前数据库已切换为 ${this.result.databaseSwitched}`
      return this.result.restored
        ? `已恢复 ${this.result.restored}。恢复前保护备份：${this.result.safetyBackup}`
        : `备份创建成功：${this.result.name}（${this.formatBytes(this.result.size)}）`
    }
  },
  methods: {
    filterBackup(input, option) {
      const backup = this.backups.find(item => item.name === option.key)
      return Boolean(backup && backup.name.toLowerCase().includes(input.toLowerCase()))
    },
    async load() {
      this.loading = true
      this.error = ''
      try {
        const { data } = await listDatabaseBackups()
        this.databaseType = data.databaseType
        this.currentDatabase = data.currentDatabase || ''
        this.databases = data.databases || []
        if (!this.databases.some(item => item.name === this.targetDatabase)) {
          this.targetDatabase = this.databases.find(item => item.name !== this.currentDatabase)?.name
        }
        this.backupDirectory = data.backupDirectory
        this.backups = data.backups || []
        if (!this.backups.some(item => item.name === this.selectedName)) this.selectedName = this.backups.length ? this.backups[0].name : undefined
      } catch (error) {
        this.error = error.message || '读取数据库备份列表失败'
      } finally {
        this.loading = false
      }
    },
    async create() {
      this.creating = true
      this.error = ''
      this.result = null
      try {
        this.result = (await createDatabaseBackup()).data
        await this.load()
        this.selectedName = this.result.name
        this.$message.success('数据库备份已创建')
      } catch (error) {
        this.error = error.message || '数据库备份失败'
      } finally {
        this.creating = false
      }
    },
    openRestore() {
      if (!this.selectedName) return
      this.confirmation = ''
      this.error = ''
      this.restoreVisible = true
    },
    async restore() {
      if (!this.selectedName || this.confirmation !== this.selectedName || this.restoring) return
      this.restoring = true
      this.error = ''
      this.result = null
      try {
        this.result = (await restoreDatabaseBackup({ name: this.selectedName, confirmation: this.confirmation })).data
        this.restoreVisible = false
        this.confirmation = ''
        await this.load()
        this.$message.success('数据库恢复完成')
      } catch (error) {
        this.error = error.message || '数据库恢复失败'
        this.restoreVisible = false
      } finally {
        this.restoring = false
      }
    },
    openSwitch() {
      if (!this.targetDatabase || this.targetDatabase === this.currentDatabase || this.switching) return
      this.switchConfirmation = ''
      this.error = ''
      this.switchVisible = true
    },
    async switchToTarget() {
      if (!this.targetDatabase || this.switchConfirmation !== this.targetDatabase || this.switching) return
      const target = this.targetDatabase
      this.switching = true
      this.error = ''
      this.result = null
      try {
        await switchDatabase({ target })
        this.switchVisible = false
        this.switchConfirmation = ''
        const deadline = Date.now() + 120000
        while (Date.now() < deadline) {
          await new Promise(resolve => setTimeout(resolve, 2000))
          try {
            const { data } = await listDatabaseBackups()
            this.databaseType = data.databaseType
            this.currentDatabase = data.currentDatabase || ''
            this.databases = data.databases || []
            this.backupDirectory = data.backupDirectory
            this.backups = data.backups || []
            if (this.currentDatabase === target) {
              this.result = { databaseSwitched: target }
              this.$message.success('当前数据库已切换')
              return
            }
          } catch (_) {
            // The service is restarting; keep polling until it returns or times out.
          }
        }
        throw new Error('切换未能在限定时间内完成；请刷新页面确认当前数据库状态')
      } catch (error) {
        this.error = error.message || '数据库切换失败'
      } finally {
        this.switching = false
      }
    },
    formatBytes(bytes) {
      const value = Number(bytes || 0)
      if (value < 1024) return value + ' B'
      if (value < 1024 * 1024) return (value / 1024).toFixed(1) + ' KB'
      if (value < 1024 * 1024 * 1024) return (value / 1024 / 1024).toFixed(2) + ' MB'
      return (value / 1024 / 1024 / 1024).toFixed(2) + ' GB'
    },
    formatTime(value) { return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—' }
  },
  created() { this.load() }
}
</script>

<style scoped>
.heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 18px; }
.heading h2 { margin: 0 0 8px; }
.heading p { color: #7b8798; margin: 0; line-height: 1.8; }
.heading-actions { display: flex; gap: 8px; }
.database-switch { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; padding: 14px 16px; margin: 0 0 16px; border: 1px solid #d8e5e7; border-radius: 6px; background: #f4fbfa; }
.switch-current { display: flex; align-items: baseline; gap: 10px; min-width: 220px; }
.switch-current strong { color: #0b806f; }
.switch-label { color: #64748b; }
.switch-controls { display: flex; align-items: center; gap: 8px; margin-left: auto; }
.database-select { width: 260px; }
.database-switch > p { flex: 1 0 100%; margin: 0; color: #64748b; font-size: 12px; }
.database-meta { margin: 18px 0; }
.restore-panel { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; padding: 16px; margin: 18px 0; background: #f7f9fc; border: 1px solid #e8edf3; border-radius: 6px; }
.restore-panel > div { flex: 1 1 220px; }
.restore-panel p { color: #7b8798; margin: 4px 0 0; }
.backup-select { flex: 1 1 360px; max-width: 100%; }
.result { margin-top: 16px; overflow-wrap: anywhere; }
.restore-name { margin-top: 16px; overflow-wrap: anywhere; }
@media (max-width: 720px) { .heading, .restore-panel, .database-switch, .switch-controls { align-items: stretch; flex-direction: column; } .heading-actions { flex-wrap: wrap; } .database-select { width: 100%; } .switch-controls { margin-left: 0; } }
</style>
