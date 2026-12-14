<template>
  <a-card :bordered="false" class="database-backup">
    <a-tabs v-model="activeTab">
      <a-tab-pane key="database" tab="数据库备份与恢复">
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
        <a-descriptions class="database-meta" bordered size="small" :column="1">
          <a-descriptions-item label="数据库类型">{{ databaseType || '读取中' }}</a-descriptions-item>
          <a-descriptions-item label="当前数据库">{{ currentDatabase || '读取中' }}</a-descriptions-item>
          <a-descriptions-item label="当前备份版本"
            ><a-tag v-if="currentBackup" color="green">{{ currentBackup }}</a-tag
            ><span v-else>尚未绑定备份版本</span></a-descriptions-item
          >
          <a-descriptions-item label="备份目录"
            ><code>{{ backupDirectory || '读取中' }}</code></a-descriptions-item
          >
        </a-descriptions>
        <a-alert class="current-version" type="info" show-icon message="版本标识说明" description="绿色“当前版本”标记表示最近创建或恢复的数据库备份基线。业务数据后续仍会变化；如需保存当前最新数据，请手动创建备份。" />
        <div class="restore-panel">
          <div>
            <strong>选择恢复版本</strong>
            <p>从已有备份中选择要恢复的数据库版本。</p>
          </div>
          <a-select v-model="selectedName" show-search option-filter-prop="children" :filter-option="filterBackup" placeholder="按备份名称选择版本" :disabled="!backups.length" class="backup-select">
            <a-select-option v-for="backup in backups" :key="backup.name" :value="backup.name"
              >{{ backup.current ? '【当前版本】' : '' }}{{ backup.displayName || backup.name }} · {{ formatTime(backup.modifiedAt) }} · {{ formatBytes(backup.size) }}</a-select-option
            >
          </a-select>
          <a-button type="danger" icon="rollback" :disabled="!selectedName || loading || creating" @click="openRestore">恢复所选版本</a-button>
        </div>
        <div class="backup-delete-toolbar">
          <span>已选择 {{ selectedBackupNames.length }} 个备份</span>
          <a-button type="danger" icon="delete" :disabled="!selectedBackupNames.length || deleting" @click="openDeleteSelected">删除所选备份</a-button>
        </div>
        <a-table size="middle" row-key="name" :columns="columns" :data-source="backups" :row-selection="rowSelection" :loading="loading" :pagination="{ pageSize: 10, showTotal: n => '共 ' + n + ' 个备份' }">
          <template slot="backupName" slot-scope="value, record"
            ><a-tag v-if="record.current" color="green">当前版本</a-tag><a @click="selectedName = value">{{ record.displayName || value }}</a></template
          >
          <template slot="size" slot-scope="value">{{ formatBytes(value) }}</template>
          <template slot="modifiedAt" slot-scope="value">{{ formatTime(value) }}</template>
          <template slot="operations" slot-scope="value, record"><a @click="openRename(record, 'database')">编辑名称</a><a class="delete-link" @click="openDeleteOne(record)">删除</a></template>
        </a-table>
        <a-empty v-if="!loading && !backups.length" description="尚无数据库备份。点击“立即备份”创建第一个版本。" />
        <a-alert v-if="result" class="result" type="success" show-icon :message="resultMessage" />
        <a-alert v-if="error" class="result" type="error" show-icon :message="error" />
      </a-tab-pane>
      <a-tab-pane key="project" tab="项目代码备份与恢复">
        <div class="heading">
          <div>
            <h2>项目代码备份与恢复</h2>
            <p>仅备份和恢复线上前端 dist 与后端 JAR，不包含源码、配置文件或数据库。</p>
          </div>
          <div class="heading-actions">
            <a-button icon="reload" :loading="codeLoading" @click="loadCodeBackups">刷新列表</a-button>
            <a-button type="primary" icon="cloud-download" :loading="codeCreating" @click="createCodeBackup">立即备份代码</a-button>
          </div>
        </div>
        <a-descriptions class="database-meta" bordered size="small" :column="1">
          <a-descriptions-item label="当前线上代码版本"
            ><code>{{ currentCodeVersion ? 'SHA-256 ' + currentCodeVersion : '读取中' }}</code></a-descriptions-item
          >
          <a-descriptions-item label="后端 JAR 更新时间">{{ formatTime(currentCodeVersionAt) }}</a-descriptions-item>
          <a-descriptions-item label="代码备份目录"
            ><code>{{ codeBackupDirectory || '读取中' }}</code></a-descriptions-item
          >
          <a-descriptions-item label="备份内容">前端 dist + 后端 JAR</a-descriptions-item>
        </a-descriptions>
        <a-alert
          class="current-version"
          type="success"
          show-icon
          message="当前运行版本"
          :description="'当前线上 dist 与后端 JAR 的版本标识：SHA-256 ' + (currentCodeVersion || '读取中') + '。恢复到其他备份后，此标识会随当前文件版本改变。'"
        />
        <div class="restore-panel">
          <div>
            <strong>选择恢复版本</strong>
            <p>备份只包含线上 dist 和后端 JAR。</p>
          </div>
          <a-select v-model="selectedCodeName" show-search option-filter-prop="children" :filter-option="filterCodeBackup" placeholder="按备份名称选择版本" :disabled="!codeBackups.length" class="backup-select">
            <a-select-option v-for="backup in codeBackups" :key="backup.name" :value="backup.name"
              >{{ backup.current ? '【当前版本】' : '' }}{{ backup.displayName || backup.name }} · {{ formatTime(backup.modifiedAt) }} · {{ formatBytes(backup.size) }}</a-select-option
            >
          </a-select>
          <a-button type="danger" icon="rollback" :disabled="!selectedCodeName || codeRestoring" :loading="codeRestoring" @click="openCodeRestore">恢复所选版本</a-button>
        </div>
        <div class="backup-delete-toolbar">
          <span>已选择 {{ selectedCodeNames.length }} 个代码备份</span><a-button type="danger" icon="delete" :disabled="!selectedCodeNames.length || codeDeleting" @click="openCodeDeleteSelected">删除所选备份</a-button>
        </div>
        <a-table size="middle" row-key="name" :columns="codeColumns" :data-source="codeBackups" :row-selection="codeRowSelection" :loading="codeLoading" :pagination="{ pageSize: 10, showTotal: n => '共 ' + n + ' 个备份' }">
          <template slot="codeName" slot-scope="value, record"
            ><a-tag v-if="record.current" color="green">当前版本</a-tag><a @click="selectedCodeName = value">{{ record.displayName || value }}</a></template
          >
          <template slot="codeSize" slot-scope="value">{{ formatBytes(value) }}</template>
          <template slot="codeModified" slot-scope="value">{{ formatTime(value) }}</template>
          <template slot="codeOperations" slot-scope="value, record"><a @click="openRename(record, 'project')">编辑名称</a><a class="delete-link" @click="openCodeDeleteOne(record)">删除</a></template>
        </a-table>
        <a-empty v-if="!codeLoading && !codeBackups.length" description="尚无项目代码备份。点击“立即备份代码”创建第一个版本。" />
        <a-alert v-if="codeError" class="result" type="error" show-icon :message="codeError" />
      </a-tab-pane>
    </a-tabs>
    <a-modal
      title="确认恢复数据库"
      :visible="restoreVisible"
      :confirm-loading="restoring"
      :ok-button-props="{ props: { disabled: confirmation !== selectedDisplayName } }"
      ok-text="确认覆盖并恢复"
      cancel-text="取消"
      :mask-closable="false"
      @ok="restore"
      @cancel="restoreVisible = false"
    >
      <a-alert type="error" show-icon message="当前数据库将被所选备份的全部内容覆盖，此操作无法撤销。恢复不会自动备份当前数据；若尚未手动备份，当前数据可能丢失。" />
      <p class="restore-name">
        恢复版本：<code>{{ selectedDisplayName }}</code>
      </p>
      <p>恢复会直接覆盖当前数据库，不会自动创建新的备份版本。需要保留当前数据时，请先手动创建备份。</p>
      <a-form-model layout="vertical">
        <a-form-model-item :label="'输入版本名称确认恢复：' + selectedDisplayName">
          <a-input v-model="confirmation" autocomplete="off" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
    <a-modal
      title="切换当前数据库"
      :visible="switchVisible"
      :confirm-loading="switching"
      :ok-button-props="{ props: { disabled: switchConfirmation !== targetDatabase || switching } }"
      ok-text="备份并切换"
      cancel-text="取消"
      :mask-closable="false"
      @ok="switchToTarget"
      @cancel="switchVisible = false"
    >
      <a-alert type="warning" show-icon :message="'将当前服务从 ' + currentDatabase + ' 切换到 ' + targetDatabase" description="系统会先分别备份当前库和目标库，再切换连接、重启服务并验证迁移。切换不会合并数据库数据。" />
      <p class="restore-name">业务备份仍保存在独立备份列表中；切换数据库不会恢复或复制备份内容。</p>
      <a-form-model layout="vertical">
        <a-form-model-item :label="'输入目标数据库名称确认：' + targetDatabase">
          <a-input v-model="switchConfirmation" autocomplete="off" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
    <a-modal
      title="删除数据库备份"
      :visible="deleteVisible"
      :confirm-loading="deleting"
      :ok-button-props="{ props: { disabled: deleteConfirmation !== '删除' || deleting } }"
      ok-text="确认删除"
      cancel-text="取消"
      :mask-closable="false"
      @ok="deleteSelected"
      @cancel="deleteVisible = false"
    >
      <a-alert type="error" show-icon message="删除后无法从本页面恢复，请确认选中的备份版本。" />
      <p class="delete-summary">将删除 {{ deleteNames.length }} 个备份：</p>
      <ul class="delete-names">
        <li v-for="name in deleteNames" :key="name">
          <code>{{ name }}</code>
        </li>
      </ul>
      <a-form-model layout="vertical"
        ><a-form-model-item label="输入“删除”确认操作"><a-input v-model="deleteConfirmation" autocomplete="off" /></a-form-model-item
      ></a-form-model>
    </a-modal>
    <a-modal
      title="确认恢复项目代码"
      :visible="codeRestoreVisible"
      :confirm-loading="codeRestoring"
      :ok-button-props="{ props: { disabled: codeRestoreConfirmation !== selectedCodeDisplayName || codeRestoring } }"
      ok-text="确认覆盖并恢复"
      cancel-text="取消"
      :mask-closable="false"
      @ok="restoreCodeBackup"
      @cancel="codeRestoreVisible = false"
    >
      <a-alert type="error" show-icon message="所选版本的前端 dist 和后端 JAR 将覆盖当前线上文件，后端会重启。恢复不会自动备份当前代码；若尚未手动备份，当前代码可能丢失。" />
      <p class="restore-name">
        恢复版本：<code>{{ selectedCodeDisplayName }}</code>
      </p>
      <p>恢复会直接覆盖当前线上代码，不会自动创建新的代码备份版本。需要保留当前代码时，请先手动备份。</p>
      <a-form-model layout="vertical"
        ><a-form-model-item :label="'输入版本名称确认恢复：' + selectedCodeDisplayName"><a-input v-model="codeRestoreConfirmation" autocomplete="off" /></a-form-model-item
      ></a-form-model>
    </a-modal>
    <a-modal
      title="删除项目代码备份"
      :visible="codeDeleteVisible"
      :confirm-loading="codeDeleting"
      :ok-button-props="{ props: { disabled: codeDeleteConfirmation !== '删除' || codeDeleting } }"
      ok-text="确认删除"
      cancel-text="取消"
      :mask-closable="false"
      @ok="deleteCodeBackups"
      @cancel="codeDeleteVisible = false"
    >
      <a-alert type="error" show-icon message="删除后无法从本页面恢复，请确认选中的代码备份。" />
      <p class="delete-summary">将删除 {{ codeDeleteNames.length }} 个备份：</p>
      <ul class="delete-names">
        <li v-for="name in codeDeleteNames" :key="name">
          <code>{{ name }}</code>
        </li>
      </ul>
      <a-form-model layout="vertical"
        ><a-form-model-item label="输入“删除”确认操作"><a-input v-model="codeDeleteConfirmation" autocomplete="off" /></a-form-model-item
      ></a-form-model>
    </a-modal>
    <a-modal
      title="编辑备份版本名称"
      :visible="renameVisible"
      :confirm-loading="renaming"
      :ok-button-props="{ props: { disabled: !renameDisplayName.trim() || renaming } }"
      ok-text="保存"
      cancel-text="取消"
      :mask-closable="false"
      @ok="saveRename"
      @cancel="renameVisible = false"
    >
      <a-form-model layout="vertical">
        <a-form-model-item label="版本名称"><a-input v-model="renameDisplayName" :max-length="100" autocomplete="off" @pressEnter="saveRename" /></a-form-model-item>
      </a-form-model>
    </a-modal>
  </a-card>
</template>

<script>
import {
  listDatabaseBackups,
  createDatabaseBackup,
  restoreDatabaseBackup,
  switchDatabase,
  deleteDatabaseBackups,
  renameDatabaseBackup,
  listProjectCodeBackups,
  createProjectCodeBackup,
  deleteProjectCodeBackups,
  renameProjectCodeBackup,
  restoreProjectCodeBackup,
  getProjectCodeRestoreStatus
} from '/src/api/system/databaseBackup.js'

export default {
  name: 'DatabaseBackup',
  data: () => ({
    loading: false,
    activeTab: 'database',
    creating: false,
    restoring: false,
    switching: false,
    deleting: false,
    restoreVisible: false,
    switchVisible: false,
    deleteVisible: false,
    renameVisible: false,
    renaming: false,
    renameType: 'database',
    renameName: '',
    renameDisplayName: '',
    deleteConfirmation: '',
    deleteNames: [],
    selectedBackupNames: [],
    codeLoading: false,
    codeCreating: false,
    codeRestoring: false,
    codeDeleting: false,
    codeRestoreVisible: false,
    codeDeleteVisible: false,
    codeRestoreConfirmation: '',
    codeDeleteConfirmation: '',
    selectedCodeName: undefined,
    selectedCodeNames: [],
    codeDeleteNames: [],
    codeBackups: [],
    codeError: '',
    currentCodeVersion: '',
    currentCodeVersionAt: '',
    codeBackupDirectory: '',
    switchConfirmation: '',
    targetDatabase: undefined,
    currentDatabase: '',
    currentBackup: '',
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
      { title: '版本状态', dataIndex: 'current', key: 'current', width: 110, customRender: (value, row) => (value ? '当前版本' : row.currentKnown ? '历史备份' : '未标识') },
      { title: '文件大小', dataIndex: 'size', key: 'size', width: 140, scopedSlots: { customRender: 'size' } },
      { title: '备份时间', dataIndex: 'modifiedAt', key: 'modifiedAt', width: 210, scopedSlots: { customRender: 'modifiedAt' } },
      { title: '操作', key: 'operations', width: 150, scopedSlots: { customRender: 'operations' } }
    ],
    codeColumns: [
      { title: '备份名称', dataIndex: 'name', key: 'name', scopedSlots: { customRender: 'codeName' } },
      { title: '版本状态', dataIndex: 'current', key: 'current', width: 110, customRender: value => (value ? '当前版本' : '历史备份') },
      { title: '文件大小', dataIndex: 'size', key: 'size', width: 140, scopedSlots: { customRender: 'codeSize' } },
      { title: '备份时间', dataIndex: 'modifiedAt', key: 'modifiedAt', width: 210, scopedSlots: { customRender: 'codeModified' } },
      { title: '操作', key: 'operations', width: 150, scopedSlots: { customRender: 'codeOperations' } }
    ]
  }),
  computed: {
    selectedDisplayName() {
      const backup = this.backups.find(item => item.name === this.selectedName)
      return backup ? backup.displayName || backup.name : ''
    },
    selectedCodeDisplayName() {
      const backup = this.codeBackups.find(item => item.name === this.selectedCodeName)
      return backup ? backup.displayName || backup.name : ''
    },
    resultMessage() {
      if (!this.result) return ''
      if (this.result.databaseSwitched) return `当前数据库已切换为 ${this.result.databaseSwitched}`
      return this.result.restored ? `已恢复备份版本 ${this.result.restored}` : `备份创建成功：${this.result.name}（${this.formatBytes(this.result.size)}）`
    },
    rowSelection() {
      return {
        selectedRowKeys: this.selectedBackupNames,
        onChange: keys => {
          this.selectedBackupNames = keys
        }
      }
    },
    codeRowSelection() {
      return {
        selectedRowKeys: this.selectedCodeNames,
        onChange: keys => {
          this.selectedCodeNames = keys
        }
      }
    }
  },
  watch: {
    activeTab(tab) {
      if (tab === 'project' && !this.codeBackups.length) this.loadCodeBackups()
    }
  },
  methods: {
    filterCodeBackup(input, option) {
      const backup = this.codeBackups.find(item => item.name === option.key)
      return Boolean(backup && `${backup.displayName || ''} ${backup.name}`.toLowerCase().includes(input.toLowerCase()))
    },
    async loadCodeBackups() {
      this.codeLoading = true
      this.codeError = ''
      try {
        const { data } = await listProjectCodeBackups()
        this.codeBackups = data.backups || []
        this.currentCodeVersion = data.currentVersion || ''
        this.currentCodeVersionAt = data.currentVersionAt || ''
        this.codeBackupDirectory = data.backupDirectory || ''
        this.selectedCodeNames = this.selectedCodeNames.filter(name => this.codeBackups.some(item => item.name === name))
        if (!this.codeBackups.some(item => item.name === this.selectedCodeName)) {
          const current = this.codeBackups.find(item => item.current)
          this.selectedCodeName = current ? current.name : this.codeBackups.length ? this.codeBackups[0].name : undefined
        }
      } catch (error) {
        this.codeError = error.message || '读取项目代码备份列表失败'
      } finally {
        this.codeLoading = false
      }
    },
    async createCodeBackup() {
      this.codeCreating = true
      this.codeError = ''
      try {
        const { data } = await createProjectCodeBackup()
        await this.loadCodeBackups()
        this.selectedCodeName = data.name
        this.$message.success('项目代码备份已创建')
      } catch (error) {
        this.codeError = error.message || '创建项目代码备份失败'
      } finally {
        this.codeCreating = false
      }
    },
    openRename(backup, type) {
      this.renameType = type
      this.renameName = backup.name
      this.renameDisplayName = backup.displayName || backup.name
      this.renameVisible = true
    },
    async saveRename() {
      const displayName = this.renameDisplayName.trim()
      if (this.renaming || !displayName) return
      this.renaming = true
      try {
        const rename = this.renameType === 'project' ? renameProjectCodeBackup : renameDatabaseBackup
        await rename({ name: this.renameName, displayName })
        this.renameVisible = false
        if (this.renameType === 'project') await this.loadCodeBackups()
        else await this.load()
        this.$message.success('备份版本名称已更新')
      } catch (error) {
        if (this.renameType === 'project') this.codeError = error.message || '修改项目代码备份名称失败'
        else this.error = error.message || '修改数据库备份名称失败'
      } finally {
        this.renaming = false
      }
    },
    openCodeRestore() {
      if (!this.selectedCodeName) return
      this.codeRestoreConfirmation = ''
      this.codeError = ''
      this.codeRestoreVisible = true
    },
    async restoreCodeBackup() {
      if (this.codeRestoring || this.codeRestoreConfirmation !== this.selectedCodeDisplayName) return
      this.codeRestoring = true
      this.codeError = ''
      try {
        const { data } = await restoreProjectCodeBackup({ name: this.selectedCodeName, confirmation: this.codeRestoreConfirmation })
        this.codeRestoreVisible = false
        this.codeRestoreConfirmation = ''
        this.$message.info('正在恢复项目代码，后端服务重启后会自动确认结果')
        const deadline = Date.now() + 120000
        let restoreResult
        while (Date.now() < deadline) {
          await new Promise(resolve => setTimeout(resolve, 2000))
          try {
            const status = (await getProjectCodeRestoreStatus(data.operationId)).data
            if (status.state === 'completed') {
              restoreResult = status
              break
            }
            if (status.state === 'failed') throw new Error(status.message || '项目代码恢复失败')
          } catch (error) {
            if (error.message && error.message !== 'Network Error' && !error.message.toLowerCase().includes('timeout')) throw error
          }
        }
        if (!restoreResult) throw new Error('项目代码恢复任务仍未完成，请刷新查看服务状态')
        await this.loadCodeBackups()
        this.$message.success(`项目代码已恢复：${this.selectedCodeName}`)
      } catch (error) {
        this.codeError = error.message || '项目代码恢复失败'
        this.codeRestoreVisible = false
      } finally {
        this.codeRestoring = false
      }
    },
    openCodeDeleteOne(backup) {
      this.codeDeleteNames = [backup.name]
      this.codeDeleteConfirmation = ''
      this.codeError = ''
      this.codeDeleteVisible = true
    },
    openCodeDeleteSelected() {
      if (!this.selectedCodeNames.length) return
      this.codeDeleteNames = [...this.selectedCodeNames]
      this.codeDeleteConfirmation = ''
      this.codeError = ''
      this.codeDeleteVisible = true
    },
    async deleteCodeBackups() {
      if (this.codeDeleting || this.codeDeleteConfirmation !== '删除' || !this.codeDeleteNames.length) return
      this.codeDeleting = true
      this.codeError = ''
      try {
        const { data } = await deleteProjectCodeBackups(this.codeDeleteNames)
        this.codeDeleteVisible = false
        this.selectedCodeNames = this.selectedCodeNames.filter(name => !this.codeDeleteNames.includes(name))
        if (this.codeDeleteNames.includes(this.selectedCodeName)) this.selectedCodeName = undefined
        this.codeDeleteNames = []
        this.codeDeleteConfirmation = ''
        await this.loadCodeBackups()
        this.$message.success(`已删除 ${data.deleted} 个项目代码备份`)
      } catch (error) {
        this.codeError = error.message || '删除项目代码备份失败'
        this.codeDeleteVisible = false
      } finally {
        this.codeDeleting = false
      }
    },
    filterBackup(input, option) {
      const backup = this.backups.find(item => item.name === option.key)
      return Boolean(backup && `${backup.displayName || ''} ${backup.name}`.toLowerCase().includes(input.toLowerCase()))
    },
    async load() {
      this.loading = true
      this.error = ''
      try {
        const { data } = await listDatabaseBackups()
        this.databaseType = data.databaseType
        this.currentDatabase = data.currentDatabase || ''
        this.currentBackup = data.currentBackup || ''
        this.databases = data.databases || []
        if (!this.databases.some(item => item.name === this.targetDatabase)) {
          this.targetDatabase = this.databases.find(item => item.name !== this.currentDatabase)?.name
        }
        this.backupDirectory = data.backupDirectory
        this.backups = data.backups || []
        this.selectedBackupNames = this.selectedBackupNames.filter(name => this.backups.some(item => item.name === name))
        if (!this.backups.some(item => item.name === this.selectedName)) {
          const current = this.backups.find(item => item.current)
          this.selectedName = current ? current.name : this.backups.length ? this.backups[0].name : undefined
        }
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
      if (!this.selectedName || this.confirmation !== this.selectedDisplayName || this.restoring) return
      this.restoring = true
      this.error = ''
      this.result = null
      try {
        this.result = (await restoreDatabaseBackup({ name: this.selectedName, confirmation: this.confirmation })).data
        this.restoreVisible = false
        this.confirmation = ''
        this.$message.success('数据库已恢复，所有用户需要重新登录')
        await this.$store.dispatch('Logout')
        const loginUrl = this.$router.resolve({ path: '/user/login' }).href
        window.location.replace(loginUrl)
      } catch (error) {
        this.error = error.message || '数据库恢复失败'
        this.restoreVisible = false
      } finally {
        this.restoring = false
      }
    },
    openDeleteOne(backup) {
      this.deleteNames = [backup.name]
      this.deleteConfirmation = ''
      this.error = ''
      this.deleteVisible = true
    },
    openDeleteSelected() {
      if (!this.selectedBackupNames.length) return
      this.deleteNames = [...this.selectedBackupNames]
      this.deleteConfirmation = ''
      this.error = ''
      this.deleteVisible = true
    },
    async deleteSelected() {
      if (this.deleting || this.deleteConfirmation !== '删除' || !this.deleteNames.length) return
      this.deleting = true
      this.error = ''
      try {
        const { data } = await deleteDatabaseBackups(this.deleteNames)
        this.deleteVisible = false
        this.selectedBackupNames = this.selectedBackupNames.filter(name => !this.deleteNames.includes(name))
        if (this.deleteNames.includes(this.selectedName)) this.selectedName = undefined
        this.deleteNames = []
        this.deleteConfirmation = ''
        await this.load()
        this.$message.success(`已删除 ${data.deleted} 个数据库备份`)
      } catch (error) {
        this.error = error.message || '删除数据库备份失败'
        this.deleteVisible = false
      } finally {
        this.deleting = false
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
            this.currentBackup = data.currentBackup || ''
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
    formatTime(value) {
      return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
    }
  },
  created() {
    this.load()
  }
}
</script>

<style scoped>
.heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}
.heading h2 {
  margin: 0 0 8px;
}
.heading p {
  color: #7b8798;
  margin: 0;
  line-height: 1.8;
}
.heading-actions {
  display: flex;
  gap: 8px;
}
.database-switch {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 14px 16px;
  margin: 0 0 16px;
  border: 1px solid #d8e5e7;
  border-radius: 6px;
  background: #f4fbfa;
}
.switch-current {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 220px;
}
.switch-current strong {
  color: #0b806f;
}
.switch-label {
  color: #64748b;
}
.switch-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.database-select {
  width: 260px;
}
.database-switch > p {
  flex: 1 0 100%;
  margin: 0;
  color: #64748b;
  font-size: 12px;
}
.database-meta {
  margin: 18px 0;
}
.current-version {
  margin: 12px 0 16px;
}
.restore-panel {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 16px;
  margin: 18px 0;
  background: #f7f9fc;
  border: 1px solid #e8edf3;
  border-radius: 6px;
}
.restore-panel > div {
  flex: 1 1 220px;
}
.restore-panel p {
  color: #7b8798;
  margin: 4px 0 0;
}
.backup-select {
  flex: 1 1 360px;
  max-width: 100%;
}
.result {
  margin-top: 16px;
  overflow-wrap: anywhere;
}
.restore-name {
  margin-top: 16px;
  overflow-wrap: anywhere;
}
.backup-delete-toolbar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  margin: 14px 0 8px;
  color: #64748b;
}
.delete-link {
  color: #c0392b;
  margin-left: 5px;
}
.delete-summary {
  margin: 16px 0 8px;
}
.delete-names {
  max-height: 180px;
  overflow: auto;
  padding-left: 20px;
  margin: 0 0 12px;
}
.delete-names li {
  margin: 4px 0;
  overflow-wrap: anywhere;
}
.delete-names code {
  white-space: normal;
  overflow-wrap: anywhere;
}
@media (max-width: 720px) {
  .heading,
  .restore-panel,
  .database-switch,
  .switch-controls {
    align-items: stretch;
    flex-direction: column;
  }
  .heading-actions {
    flex-wrap: wrap;
  }
  .database-select {
    width: 100%;
  }
  .switch-controls {
    margin-left: 0;
  }
}
</style>
