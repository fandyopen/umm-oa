import request from '/src/utils/axios/request.js'

// 上传文件
export function commonUpload(data) {
  return request({
    url: '/common/upload',
    method: 'post',
    data
  })
}

// 不根据权限查询所有用户列表
export function queryAll(query) {
  return request({
    url: '/system/user/list/queryAll',
    method: 'get',
    params: query
  })
}

// 删除用户
export function delUser(userId, moduleId) {
  return request({
    url: '/system/user/' + userId,
    method: 'delete',
    params: { moduleId }
  })
}

// 查询用户个人信息
export function getUserProfile() {
  return request({
    url: '/system/user/profile',
    method: 'get'
  })
}

// 修改用户个人信息
export function updateUserProfile(data) {
  return request({
    url: '/system/user/profile',
    method: 'put',
    data: data
  })
}

// 用户密码重置
export function updateUserPwd(oldPassword, newPassword) {
  const data = {
    oldPassword,
    newPassword
  }
  return request({
    url: '/system/user/profile/updatePwd',
    method: 'put',
    data
  })
}

// 用户头像上传
export function uploadAvatar(data) {
  return request({
    url: '/system/user/profile/avatar',
    method: 'post',
    data: data
  })
}

// 修改成员
export function editUser(data, moduleId) {
  return request({
    url: '/system/user/edit',
    method: 'put',
    params: moduleId ? { moduleId } : undefined,
    data: data
  })
}

export const getMemberIdentityOptions = moduleId => request({ url: '/system/user/member-identity-options', method: 'get', params: { moduleId } })

export const getAssignableMemberRoles = () => request({ url: '/system/user/assignable-roles', method: 'get' })

export const getMemberRoleOptions = () => request({ url: '/system/user/member-role-options', method: 'get' })

// excel 导入成员
export function excelImport(data) {
  return request({
    url: '/system/user/excel_import',
    method: 'post',
    data: data
  })
}
