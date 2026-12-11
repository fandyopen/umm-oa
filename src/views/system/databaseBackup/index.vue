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
    <a-alert type="warning" show-icon message="恢复会用所选备份覆盖当前数据库中的全部数据。" description="恢复前系统会自动生成当前数据库的保护备份。请先确认所选版本和备份时间，恢复期间请避免操作系统业务。" />
    <a-descriptions class="database-meta" bordered size="small" :column="1">
      <a-descriptions-item label="数据库类型">{{ databaseType || '读取中' }}</a-descriptions-item>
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
  </a-card>
</template>

<script>
import { listDatabaseBackups, createDatabaseBackup, restoreDatabaseBackup } from '/src/api/system/databaseBackup.js'

export default {
  name: 'DatabaseBackup',
  data: () => ({
    loading: false,
    creating: false,
    restoring: false,
    restoreVisible: false,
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
.database-meta { margin: 18px 0; }
.restore-panel { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; padding: 16px; margin: 18px 0; background: #f7f9fc; border: 1px solid #e8edf3; border-radius: 6px; }
.restore-panel > div { flex: 1 1 220px; }
.restore-panel p { color: #7b8798; margin: 4px 0 0; }
.backup-select { flex: 1 1 360px; max-width: 100%; }
.result { margin-top: 16px; overflow-wrap: anywhere; }
.restore-name { margin-top: 16px; overflow-wrap: anywhere; }
@media (max-width: 720px) { .heading, .restore-panel { align-items: stretch; flex-direction: column; } .heading-actions { flex-wrap: wrap; } }
</style>
