export default {
  data: () => ({ pendingFormAction: '' }),
  methods: {
    async submitFormAction(action) {
      if (this.pendingFormAction) return
      this.pendingFormAction = action
      try {
        const valid = await new Promise(resolve => this.$refs.ruleForm.validate(resolve))
        // $emit does not return the listener's request. Wait for the save itself.
        if (valid && !this._isDestroyed) return await this.$listeners[action]?.(this.formData)
      } finally {
        this.pendingFormAction = ''
      }
    }
  }
}
