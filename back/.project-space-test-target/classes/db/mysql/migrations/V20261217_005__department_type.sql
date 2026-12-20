SET @dept_type_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_dept' AND column_name='dept_type');
SET @dept_type_ddl = IF(@dept_type_exists=0,'ALTER TABLE sys_dept ADD COLUMN dept_type VARCHAR(16) NOT NULL DEFAULT ''internal''','SELECT 1');
PREPARE dept_type_statement FROM @dept_type_ddl;
EXECUTE dept_type_statement;
DEALLOCATE PREPARE dept_type_statement;

UPDATE sys_dept SET dept_type='internal' WHERE dept_type IS NULL OR dept_type='';
