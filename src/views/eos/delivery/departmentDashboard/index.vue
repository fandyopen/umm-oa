<template><a-spin tip="正在进入项目总览…"/></template>
<script>
export default {name:'DeliveryDepartmentDashboard',created(){this.$router.replace({path:'/delivery/projects',query:{...this.$route.query,view:'people'}}).catch(error=>{if(error.name!=='NavigationDuplicated')this.$message.error(error.message)})}}
</script>
