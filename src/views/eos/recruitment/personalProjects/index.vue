<template><a-spin tip="正在进入我的看板…" /></template>
<script>
import { personalWorkspaceLocation } from '/src/utils/projectPortfolio.js'
export default { name: 'RecruitmentLegacyMyProjects', created() { this.$router.replace(personalWorkspaceLocation('recruitment',this.$route.query)).catch(error => { if (error.name !== 'NavigationDuplicated') this.$message.error(error.message) }) } }
</script>
