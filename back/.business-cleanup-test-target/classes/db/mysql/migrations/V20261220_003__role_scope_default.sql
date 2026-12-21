-- New roles see only their own records unless explicitly granted a wider range.
-- Existing roles and the fixed super-administrator are unchanged.
ALTER TABLE sys_role ALTER COLUMN data_scope SET DEFAULT '5';
