-- A single payroll audit entry retains every employee's previous payslip.
SET @hr_history_ddl = COALESCE((
    SELECT CONCAT('ALTER TABLE oa_hr_history MODIFY COLUMN detail_json LONGTEXT CHARACTER SET ',
                  character_set_name, ' COLLATE ', collation_name,
                  IF(is_nullable='YES', ' NULL', ' NOT NULL'))
    FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='oa_hr_history' AND column_name='detail_json'
      AND data_type IN ('tinytext', 'text', 'mediumtext')
), 'SELECT 1');
PREPARE hr_history_stmt FROM @hr_history_ddl;
EXECUTE hr_history_stmt;
DEALLOCATE PREPARE hr_history_stmt;
