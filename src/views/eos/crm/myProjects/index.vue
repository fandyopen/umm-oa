<template><a-spin tip="正在进入我的看板…" /></template>
<script>
import { crmWorkspaceLocation } from '/src/utils/projectPortfolio.js'
export default { name: 'CrmMyProjects', created() { this.$router.replace(crmWorkspaceLocation(this.$route.query)).catch(error => { if (error.name !== 'NavigationDuplicated') this.$message.error(error.message) }) } }
</script>
