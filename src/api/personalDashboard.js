import request from '/src/utils/axios/request.js'

const dashboardPerspective = perspective => ['customer', 'delivery', 'recruitment'].includes(perspective) ? perspective : 'delivery'
const base = perspective => '/project/my-dashboard/' + dashboardPerspective(perspective)
export const getPersonalDashboard = (perspective, params) => request({ url: base(perspective), method: 'get', params })
export const getPersonalProject = (perspective, id, params) => request({ url: base(perspective) + '/projects/' + id, method: 'get', params })
const departmentBase = perspective => '/project/department-dashboard/' + dashboardPerspective(perspective)
export const getDepartmentDashboard = (perspective, params) => request({ url: departmentBase(perspective), method: 'get', params })
export const getCrmDepartmentProjects = params => request({ url: departmentBase('customer') + '/projects', method: 'get', params })
export const getDepartmentPerson = (perspective, user, params) => request({ url: departmentBase(perspective) + '/people/' + user, method: 'get', params })
export const getDepartmentProject = (perspective, user, id, params) => request({ url: departmentBase(perspective) + '/people/' + user + '/projects/' + id, method: 'get', params })

export const getCrmPersonalWorkspace = params => request({ url: '/project/my-dashboard/customer/workspace', method: 'get', params })
export const getCrmWorkspaceProject = (id, params) => request({ url: '/project/my-dashboard/customer/workspace/projects/' + id, method: 'get', params })

export const getPersonalWorkspace = (perspective, params) => request({ url: base(perspective) + '/workspace', method: 'get', params })
