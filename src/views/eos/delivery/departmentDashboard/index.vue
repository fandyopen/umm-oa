<template><page-header-wrapper :breadcrumb="$store.getters.breadcrumb"><a-card :bordered="false"><h2>部门看板</h2><p>查看项目部人员关联项目的结算、回款、成本、毛利及个人提成。</p><department-profit-board perspective="delivery" /></a-card></page-header-wrapper></template>
<script>
import DepartmentProfitBoard from '/src/views/eos/components/DepartmentProfitBoard.vue'
export default {name:'DeliveryDepartmentDashboard',components:{DepartmentProfitBoard}}
</script>
