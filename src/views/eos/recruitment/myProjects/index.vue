<template><a-spin tip="正在进入经营看板…" /></template>
<script>
import { personalWorkspaceLocation } from '/src/utils/projectPortfolio.js'
export default { name: 'DeliveryLegacyMyProjects', created() { this.$router.replace(personalWorkspaceLocation('delivery',this.$route.query)).catch(error => { if (error.name !== 'NavigationDuplicated') this.$message.error(error.message) }) } }
</script>
