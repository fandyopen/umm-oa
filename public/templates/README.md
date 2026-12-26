# 模板与报表格式

所有可下载的空白模板和目录定义统一维护在此前端目录：

- `hr/catalog.json` 定义人事模板字段、导入别名和菜单分组。
- `hr/*.xlsx` 保存人事模板；`hr/all.xlsx` 是模板合集。
- `business/catalog.json` 定义客户及招聘模板字段。
- `business/*.xlsx` 保存客户、职位和人才模板。
- `finance/catalog.json` 和 `finance/*.xlsx` 保存三类通用结算模板。客户账单及合同测算页面下载时，按所选合同服务范围生成对应模板。运行 `node back/tools/build-settlement-templates.mjs` 可同步更新资料库中的通用模板和目录。

模板通过 `/templates/...` 静态地址提供。修改模板文件或字段目录并发布前端即可生效；后端只负责导入校验、权限和审批，不保存模板副本。

员工档案、员工信息导出、通讯录批量邀请共用 `hr/employee.xlsx` 的22列及顺序；`employeeReport.xlsx` 为相同空模板的兼容下载入口。模板按整理后的员工信息表保留表头及格式，仅清空人员数据，不含真实员工。职位、身份证号、薪资说明支持保存及回传。生效日期、计薪方式不属于员工信息表必需列：已有标准沿用原设置；首次工资与补贴暂存，补齐定薪资料并审批后生效。薪资查看与导出分别授权，缺少对应权限时相关10列显示 `***`，回传时忽略脱敏值。

更新目录定义后，使用 `back/tools/build-fixed-templates.mjs` 生成 Excel 模板。开发工具需要 `@oai/artifact-tool`：

```powershell
node back/tools/build-fixed-templates.mjs public/templates
```

运行 `node --test back/tools/hr-templates.test.mjs back/tools/member-import.test.mjs` 检查字段、模板表头、文本格式及导入兼容性。空白模板不包含业务数据。模板文件名保持稳定，前端通过 `cache: no-store` 获取目录和工作簿。
