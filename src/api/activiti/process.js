import request from '/src/utils/axios/request.js'

/* 办理流程 */
export function completeTask(query) {
  return request({
    url: '/project/activity/complete',
    method: 'post',
    data: query
  })
}

/* 驳回请求 */
export function rejectTask(query) {
  return request({
    url: '/project/activity/back',
    method: 'post',
    data: query
  })
}

/* 结束流程 */
export function finishTask(query) {
  return request({
    url: '/project/activity/end/process',
    method: 'post',
    data: query
  })
}

// 查询待办列表
export function listTodo(query) {
  return request({
    url: '/project/activity/taskWaitList',
    method: 'get',
    params: query
  })
}

// 查询历史活动
export function listHistory(query) {
  return request({
    url: '/activiti/process/listHistory',
    method: 'post',
    data: query
  })
}

// 查询已办列表
export function listDone(query) {
  return request({
    url: '/project/activity/taskDoneList',
    method: 'get',
    params: query
  })
}

// 获取模型有效节点
export function listFlowElementsValid(pProcessInstanceId) {
  return request({
    url: '/activiti/process/listFlowElementsValid',
    method: 'get',
    params: { pProcessInstanceId }
  })
}

// 查询用户发起的流程
export function findProcessStarted(query) {
  return request({
    url: '/project/activity/started',
    method: 'get',
    params: query
  })
}

// 撤回本人尚未被审批人处理的流程
export function withdrawStartedProcess(data) {
  return request({ url: '/project/activity/withdraw', method: 'post', data })
}

// 查询首页我的抄送
export function findTaskCopyList(params) {
  return request({
    url: '/project/activity/taskCopyList',
    method: 'get',
    params
  })
}
