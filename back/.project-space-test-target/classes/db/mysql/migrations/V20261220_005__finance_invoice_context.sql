-- Actual invoice choices and the immutable project/month source are kept with the finance document.
SET @statement=IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_finance_record' AND column_name='context_json')=0,'ALTER TABLE oa_finance_record ADD COLUMN context_json LONGTEXT','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
