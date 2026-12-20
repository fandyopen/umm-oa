<template><span /></template>
<script>
export default {
  name: 'DeliveryOverview',
  created() { this.$router.replace({ path: '/delivery/projects', query: this.$route.query, hash: this.$route.hash }) }
}
</script>
