// One in-memory handoff keeps an unsaved invoice while its missing bill is registered.
export const invoiceDraftHandoff = { value: null }
export const previousServiceMonth = () => {
  const date = new Date()
  date.setDate(1)
  date.setMonth(date.getMonth() - 1)
  return date.getFullYear() + '-' + String(date.getMonth() + 1).padStart(2, '0')
}
