-- Project service scope and charging rules are independent under the same contract.
SET @statement=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_delivery_project' AND column_name='service_settings_json')=0,'ALTER TABLE oa_delivery_project ADD COLUMN service_settings_json LONGTEXT','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_delivery_project' AND column_name='service_settings_version')=0,'ALTER TABLE oa_delivery_project ADD COLUMN service_settings_version INT NOT NULL DEFAULT 0','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
