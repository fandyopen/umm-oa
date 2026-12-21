CREATE TABLE IF NOT EXISTS oa_shared_file (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    file_key VARCHAR(128) NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(200) NOT NULL,
    file_size BIGINT NOT NULL,
    create_by BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (tenant_id, file_key)
);

INSERT INTO sys_module (module_id, tenant_id, parent_id, module_name, route_name, path, component, icon, module_sort, hidden, perms, has_flow, no_cache, redirect, status)
SELECT 341710, 1, 341100, '系统使用文档', 'SystemDocs', 'system-guides', 'Layout', 'iconfont-daimawendang', 1, 0, '', 0, 0, '', '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id = 341710);

INSERT INTO sys_module (module_id, tenant_id, parent_id, module_name, route_name, path, component, icon, module_sort, hidden, perms, has_flow, no_cache, redirect, status)
SELECT 341720, 1, 341100, '资料库', 'DocsLibrary', 'library', 'Layout', 'iconfont-wenjian', 2, 0, '', 0, 0, '', '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id = 341720);

UPDATE sys_module SET parent_id = 341710
WHERE module_id IN (341701, 341702, 341703, 341704, 341705, 341706);

INSERT INTO sys_module (module_id, tenant_id, parent_id, module_name, route_name, path, component, icon, module_sort, hidden, perms, has_flow, no_cache, redirect, status)
SELECT 341721, 1, 341720, '模板与报表下载', 'DocsTemplates', 'templates', 'docs/pages/TemplateLibrary', 'iconfont-biaoge', 1, 0, 'docs:templates:list', 0, 0, '', '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id = 341721);

INSERT INTO sys_module (module_id, tenant_id, parent_id, module_name, route_name, path, component, icon, module_sort, hidden, perms, has_flow, no_cache, redirect, status)
SELECT 341722, 1, 341720, '共享资料', 'DocsSharedFiles', 'shared-files', 'docs/pages/SharedFiles', 'iconfont-wenjian', 2, 0, 'docs:shared:list', 0, 0, '', '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id = 341722);

INSERT INTO sys_role_module (role_id, module_id)
SELECT 1, 341710 WHERE NOT EXISTS (SELECT 1 FROM sys_role_module WHERE role_id=1 AND module_id=341710);
INSERT INTO sys_role_module (role_id, module_id)
SELECT 1, 341720 WHERE NOT EXISTS (SELECT 1 FROM sys_role_module WHERE role_id=1 AND module_id=341720);
INSERT INTO sys_role_module (role_id, module_id)
SELECT 1, 341721 WHERE NOT EXISTS (SELECT 1 FROM sys_role_module WHERE role_id=1 AND module_id=341721);
INSERT INTO sys_role_module (role_id, module_id)
SELECT 1, 341722 WHERE NOT EXISTS (SELECT 1 FROM sys_role_module WHERE role_id=1 AND module_id=341722);

INSERT INTO sys_role_module (role_id, module_id)
SELECT DISTINCT grant_row.role_id, page.module_id
FROM sys_role_module grant_row JOIN sys_module old_page ON old_page.module_id=grant_row.module_id
CROSS JOIN sys_module page
WHERE old_page.parent_id=341710 AND page.module_id IN (341710,341721)
  AND NOT EXISTS (SELECT 1 FROM sys_role_module existing WHERE existing.role_id=grant_row.role_id AND existing.module_id=page.module_id);
