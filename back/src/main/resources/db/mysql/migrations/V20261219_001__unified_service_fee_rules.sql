INSERT INTO sys_dict_type(dict_name,dict_type,status)
SELECT '服务费规则','ServiceFeeRules','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_type WHERE dict_type='ServiceFeeRules');

INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status)
SELECT 6,'固定服务费／验收服务费','Fee7','ServiceFeeRules','','default','N','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='ServiceFeeRules' AND dict_value='Fee7');
