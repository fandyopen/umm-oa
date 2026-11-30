export const deliveryGuide = {
  id: 'delivery', name: '项目管理', icon: 'project',
  purpose: '接住签约后的客户需求，查看交付人员现有项目和职位负荷，手动分配后跟进交付与验收结案。',
  audience: '项目管理人员、交付负责人、协作人员、管理层',
  prerequisites: ['客户合同已有生效签署版本且可继续履约。', '交付人员为在职业务成员，角色已授权职位管理；超级管理员不作为交付人员。', '角色分别配置项目总览、项目台账、交付人员及台账操作按钮，数据范围按项目经理部门与项目参与关系控制。'],
  flow: ['生效合同交接', '建立项目', '查看人员负荷', '手动分配', '负责人接单', '关联职位推进招聘', '跟进与保证期', '验收结案'],
  pages: ['项目总览', '项目台账', '交付人员'],
  permissions: ['delivery:overview:list', 'delivery:project:list', 'delivery:people:list'],
  backend: ['DeliveryProjectController', 'DeliveryProjectService', 'DeliveryProjectActionHandler'],
  data: ['oa_delivery_project', 'oa_delivery_project_member', 'oa_delivery_project_job', 'oa_delivery_project_event', 'oa_recruit_job', 'oa_recruit_application'],
  workflows: [
    { name: '从合同建立项目', entry: '项目管理 → 项目台账 → 新建项目', roles: '项目管理人员', steps: [{ title: '选择生效合同', description: '合同自动确定客户，填写项目经理、名称、交付期限与要求。同一框架合同可按实际需求建立多个项目。' }, { title: '关联职位', description: '项目详情 → 职位与交付，关联同一客户、同一合同的已有职位。也可去新建职位，返回后再关联。一个职位只属于一个项目。' }], outcome: '形成待分配项目，不会自动创建候选人或复制招聘进度。', tips: ['新建项目不等于自动派单。'] },
    { name: '看负荷并手动分配', entry: '项目台账 → 更多 → 分配交付人员；或交付人员 → 分配项目', roles: '有分配权限的项目人员', steps: [{ title: '检查实际负荷', description: '展开人员，查看主负责、协作项目、保证期项目、在招职位和剩余招聘人数。未纳入项目的职位也计入负荷。支持姓名、手机号、编号搜索。' }, { title: '选择主负责人及协作人员', description: '选择人员并填写分配说明。未单独指定负责人的关联职位随项目主负责人分配；职位也可在项目详情中单独分配。' }, { title: '负责人接单', description: '分配生效后发送项目接单待办，负责人从待办进入项目详情，确认接单后转入交付中。' }], outcome: '分工生效并保留历史；不自动推荐、排名或调整历史候选人顾问及提成归属。', tips: ['暂无进行中任务仅表示系统没有记录到进行中项目或职位；保证期和未关联职位不会被误判为空闲。', '跨权限范围项目只显示存在负荷，不泄露项目名称或详情。'] },
    { name: '跟进、保证期与结案', entry: '项目台账 → 详情', roles: '项目经理、交付人员', steps: [{ title: '推进交付', description: '在现有招聘流程办理推荐、反馈、面试、Offer、入职，项目自动汇总职位人数及招聘成果。' }, { title: '登记项目跟进', description: '填写本次进展、问题、下一步安排和下次跟进日期。交付逾期依据项目交付期限，标签显示原因。暂停不会自动变更候选人招聘状态。' }, { title: '验收结案', description: '完成招聘目标或核实关闭剩余职位后进入保证期跟踪。处理完进行中职位、候选人保证期和异常后办理结案，财务回款在原财务模块独立跟踪。' }], outcome: '交付结果可查、人员责任可追踪，结案保留业务历史。', tips: ['暂停恢复沿用原交付期限，需要延期时明确修改。', '项目操作均复用统一按钮流程：启用并发布有效审批流程后才审批，审批通过才生效。'] }
  ],
  note: '项目交付状态与财务回款状态独立。移交不重写候选人和提成历史，客户强制清理会纳入项目及相关待办。'
}
