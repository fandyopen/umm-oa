# 模板与报表格式

所有可下载的空白模板和目录定义统一维护在此前端目录：

- `hr/catalog.json` 定义人事模板字段、导入别名和菜单分组。
- `hr/*.xlsx` 保存人事模板；`hr/all.xlsx` 是模板合集。
- `business/catalog.json` 定义客户及招聘模板字段。
- `business/*.xlsx` 保存客户、职位和人才模板。
- `finance/catalog.json` 和 `finance/*.xlsx` 保存三类通用结算模板。客户账单及合同测算页面下载时，按所选合同服务范围生成对应模板。运行 `node back/tools/build-settlement-templates.mjs` 可同步更新资料库中的通用模板和目录。

模板通过 `/templates/...` 静态地址提供。修改模板文件或字段目录并发布前端即可生效；后端只负责导入校验、权限和审批，不保存模板副本。

员工档案导入和通讯录邀请共用 `hr/employee.xlsx`。手机号、员工姓名和部门必填；员工档案导入按手机号更新已有成员，未匹配时新增成员并沿用邀请审批。薪资列有填写时，仅已有员工会按最新薪资记录更正；新成员尚无员工档案，邀请流程会跳过薪资字段并提示邀请通过后可重新导入同一文件。独立薪资标准模板和报表仍用于单独新增薪资生效版本及导入导出。邀请预览逐行显示错误，移除错误行并重新校验后才允许提交。

更新目录定义后，使用 `back/tools/build-fixed-templates.mjs` 生成 Excel 模板。开发工具需要 `@oai/artifact-tool`：

```powershell
node back/tools/build-fixed-templates.mjs public/templates
```

运行 `node --test back/tools/hr-templates.test.mjs back/tools/member-import.test.mjs` 检查字段、模板表头、文本格式及导入兼容性。空白模板不包含业务数据。模板文件名保持稳定，前端通过 `cache: no-store` 获取目录和工作簿。
