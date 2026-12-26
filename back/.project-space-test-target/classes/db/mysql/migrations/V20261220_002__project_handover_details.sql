-- Long contract clauses and invoice details must survive both handover and approval snapshots.
SET @statement=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_project_handover' AND column_name='data_json')>0,'ALTER TABLE oa_project_handover MODIFY COLUMN data_json LONGTEXT NOT NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_workflow_request' AND column_name='payload_json')>0,'ALTER TABLE oa_workflow_request MODIFY COLUMN payload_json LONGTEXT NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
