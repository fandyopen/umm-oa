-- Preserve the dashboard rename without changing the checksum of an applied migration.
UPDATE sys_module SET module_name='经营看板' WHERE module_id=341804 AND parent_id=341800 AND module_name='个人经营看板';
