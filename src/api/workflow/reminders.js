import request from '/src/utils/axios/request.js'
export const getReminderOptions = () => request({ url: '/workflow/reminder-options', method: 'get' })
export const getBusinessReminder = event => request({ url: `/workflow/business-reminders/${encodeURIComponent(event)}`, method: 'get' })
export const saveBusinessReminder = (event, data) => request({ url: `/workflow/business-reminders/${encodeURIComponent(event)}`, method: 'put', data })
export const readBusinessNotice = todo => request({ url: `/workflow/business-notices/${todo}/read`, method: 'post' })
