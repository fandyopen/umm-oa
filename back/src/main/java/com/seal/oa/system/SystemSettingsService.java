package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Typed settings share sys_config with existing parameters; never return password hashes. */
@Service
public class SystemSettingsService {
    public static final String PASSWORD_KEY = "sys.account.initialPasswordHash";
    static final String PASSWORD_DISPLAY_KEY = "sys.account.initialPasswordEncrypted";
    private static final String BUILT_IN_PASSWORD = "admin123123";
    public static final String REVISION_KEY = "sys.settings.revision";
    private static final Map<String,String> KEYS = Map.of(
            "sessionDays", "sys.account.sessionDays", "siteName", "sys.site.name",
            "adminContact", "sys.site.adminContact", "uploadMaxMb", "sys.upload.maxMb",
            "loginNotice", "sys.site.loginNotice", "themeSwitcherEnabled", "sys.theme.switcherEnabled",
            "docsEnabled", "sys.docs.enabled", "docsTitle", "sys.docs.title");
    private static final Map<String,String> LABELS = Map.of(
            "sessionDays", "登录有效期（天）", "siteName", "系统名称", "adminContact", "管理员联系方式",
            "uploadMaxMb", "通用附件上传上限（MB）", "loginNotice", "登录页公告",
            "themeSwitcherEnabled", "主题选择入口", "docsEnabled", "使用文档入口", "docsTitle", "使用文档标题");
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final InitialPasswordDisplay passwordDisplay;

    public SystemSettingsService(JdbcTemplate jdbc, PasswordEncoder encoder, InitialPasswordDisplay passwordDisplay) {
        this.jdbc=jdbc; this.encoder=encoder; this.passwordDisplay=passwordDisplay;
    }

    public static boolean managedKey(String key) {
        return key != null && (KEYS.values().stream().anyMatch(managed->managed.equalsIgnoreCase(key.trim()))
                || key.trim().toLowerCase(java.util.Locale.ROOT).startsWith(BusinessDepartments.PREFIX) || secretKey(key) || REVISION_KEY.equalsIgnoreCase(key.trim()));
    }
    public static boolean secretKey(String key) {
        return key!=null && (PASSWORD_KEY.equalsIgnoreCase(key.trim()) || PASSWORD_DISPLAY_KEY.equalsIgnoreCase(key.trim()));
    }
    public static void requireGenericWritable(String key) {
        if (managedKey(key)) throw new ApiException(409,"该参数由系统设置统一维护，请在系统设置页面修改");
    }

    public String value(String key, String fallback) {
        var rows=jdbc.queryForList("SELECT config_value FROM sys_config WHERE config_key=?",String.class,key);
        return rows.isEmpty() || rows.get(0)==null ? fallback : rows.get(0);
    }

    public Map<String,Object> publicSettings() {
        return publicSettings(snapshot(Set.of(KEYS.get("siteName"),KEYS.get("adminContact"),KEYS.get("loginNotice"))));
    }
    private Map<String,Object> publicSettings(Map<String,String> values) {
        return Map.of("siteName",values.getOrDefault(KEYS.get("siteName"),"UMM 加木企服"),
                "adminContact",values.getOrDefault(KEYS.get("adminContact"),""),"loginNotice",values.getOrDefault(KEYS.get("loginNotice"),""));
    }

    public Map<String,Object> sessionSettings() {
        var values = snapshot(Set.of(KEYS.get("siteName"), KEYS.get("adminContact"), KEYS.get("loginNotice"),
                KEYS.get("docsEnabled"), KEYS.get("docsTitle"), KEYS.get("themeSwitcherEnabled")));
        String title = values.getOrDefault(KEYS.get("docsTitle"), "");
        return Map.of("site", publicSettings(values),
                "docs", Map.of("enabled", String.valueOf(entryEnabled(values, "docsEnabled")),
                        "title", title.isBlank() ? "使用文档" : title),
                "themeSwitcherEnabled", entryEnabled(values, "themeSwitcherEnabled"));
    }

    private boolean entryEnabled(Map<String,String> values, String field) {
        String value = values.getOrDefault(KEYS.get(field), "true").trim().toLowerCase(java.util.Locale.ROOT);
        return !Set.of("false", "0", "n", "disabled").contains(value);
    }

    public Map<String,Object> view(long tenant) {
        var result = view();
        result.put("businessDepartments", new BusinessDepartments(jdbc, tenant).settings());
        return result;
    }

    public Map<String,Object> view() {
        var keys=new java.util.HashSet<>(KEYS.values());keys.addAll(Set.of(PASSWORD_KEY,PASSWORD_DISPLAY_KEY,REVISION_KEY));
        var values=snapshot(keys);
        var result=new LinkedHashMap<String,Object>(publicSettings(values));
        result.put("sessionDays",integerValue(values.getOrDefault(KEYS.get("sessionDays"),"7"),7,1,30));
        result.put("uploadMaxMb",integerValue(values.getOrDefault(KEYS.get("uploadMaxMb"),"50"),50,1,50));
        result.put("themeSwitcherEnabled", entryEnabled(values, "themeSwitcherEnabled"));
        result.put("docsEnabled", entryEnabled(values, "docsEnabled"));
        result.put("docsTitle",values.getOrDefault(KEYS.get("docsTitle"),"使用文档"));
        boolean configured=!values.getOrDefault(PASSWORD_KEY,"").isBlank();
        result.put("initialPasswordConfigured",configured);
        result.put("initialPasswordViewable",!configured || !values.getOrDefault(PASSWORD_DISPLAY_KEY,"").isBlank());
        result.put("revision",Long.parseLong(values.getOrDefault(REVISION_KEY,"0")));
        return result;
    }

    String revealInitialPassword(long revision) {
        var values=snapshot(Set.of(PASSWORD_KEY,PASSWORD_DISPLAY_KEY,REVISION_KEY));
        if (!Long.toString(revision).equals(values.getOrDefault(REVISION_KEY,"0")))
            throw new ApiException(409,"系统设置已更新，请重新加载后查看");
        String hash=values.getOrDefault(PASSWORD_KEY,"");
        if (hash.isBlank()) return BUILT_IN_PASSWORD;
        String encrypted=values.getOrDefault(PASSWORD_DISPLAY_KEY,"");
        if (encrypted.isBlank()) throw new ApiException(409,"旧版保存的默认密码无法显示，重新设置后即可查看");
        return passwordDisplay.decrypt(encrypted,hash);
    }

    @Transactional
    public Map<String,Object> save(Map<String,Object> body) {
        return save(body, null);
    }

    @Transactional
    public Map<String,Object> save(Map<String,Object> body, Long tenant) {
        if (!Set.of("revision","values").containsAll(body.keySet()) || !(body.get("values") instanceof Map<?,?> values))
            throw new ApiException(400,"系统设置参数无效");
        var allowed=new java.util.HashSet<>(KEYS.keySet());allowed.add("initialPassword");
        if (tenant != null) allowed.add("businessDepartments");
        if (values.isEmpty() || !allowed.containsAll(values.keySet())) throw new ApiException(400,"包含不支持的系统设置");
        // Migration creates this row. Lock it so multiple administrators cannot overwrite each other.
        String revision=jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key=? FOR UPDATE",String.class,REVISION_KEY);
        if (!String.valueOf(body.get("revision")).equals(revision)) throw new ApiException(409,"系统设置已被其他人修改，请重新加载后再保存");
        var validated=new LinkedHashMap<String,String>();
        for (var entry:values.entrySet()) {
            String field=String.valueOf(entry.getKey());Object raw=entry.getValue();
            String text=raw==null?"":String.valueOf(raw).trim();
            switch(field) {
                case "businessDepartments" -> {
                    new BusinessDepartments(jdbc, tenant).save(raw);
                    continue;
                }
                case "sessionDays" -> text=validateInteger(text,1,30,"登录有效期");
                case "uploadMaxMb" -> text=validateInteger(text,1,50,"上传上限");
                case "siteName", "docsTitle" -> { if(text.isEmpty()||text.length()>60)throw new ApiException(400,LABELS.get(field)+"必填且不能超过60字"); }
                case "adminContact" -> { if(text.length()>100)throw new ApiException(400,"管理员联系方式不能超过100字"); }
                case "loginNotice" -> { if(text.length()>300)throw new ApiException(400,"登录页公告不能超过300字"); }
                case "docsEnabled", "themeSwitcherEnabled" -> { if(!(raw instanceof Boolean))throw new ApiException(400,"请选择是否显示"+LABELS.get(field)); }
                case "initialPassword" -> {
                    text=raw==null?"":String.valueOf(raw);
                    if (!text.matches("^(?![0-9]+$)(?![a-zA-Z]+$)(?![^0-9a-zA-Z]+$)[^\\p{IsHan}\\s]{8,20}$"))
                        throw new ApiException(400,"默认密码须为8-20位，包含字母、数字、符号中的至少两种，不能包含中文或空格");
                }
                default -> throw new ApiException(400,"不支持的系统设置");
            }
            validated.put(field,text);
        }
        String password=validated.remove("initialPassword");
        if (password!=null) {
            String hash=encoder.encode(password);
            String encrypted=passwordDisplay.encrypt(password,hash);
            put(PASSWORD_KEY,"成员初始密码（加密）",hash);
            put(PASSWORD_DISPLAY_KEY,"成员初始密码（管理员查看）",encrypted);
        }
        validated.forEach((field,text)->put(KEYS.get(field),LABELS.get(field),text));
        put(REVISION_KEY,"系统设置版本",String.valueOf(Long.parseLong(revision)+1));
        return tenant == null ? view() : view(tenant);
    }

    public String initialPasswordHash() {
        String hash=value(PASSWORD_KEY,"");
        return hash.isBlank()?encoder.encode(BUILT_IN_PASSWORD):hash;
    }
    public long sessionTtlSeconds(long fallback) {
        String configured=value(KEYS.get("sessionDays"),"");
        return configured.isBlank()?fallback:integerValue(configured,7,1,30)*86400L;
    }
    public int uploadMaxMb() { return integerValue(value(KEYS.get("uploadMaxMb"),"50"),50,1,50); }
    public void validateUploadSize(long bytes) {
        int max=uploadMaxMb();
        if (bytes>max*1024L*1024L) throw new ApiException(400,"文件大小超过系统设置的"+max+"MB上限");
    }
    private int integerValue(String text,int fallback,int min,int max) {
        try { int value=Integer.parseInt(text);return value<min||value>max?fallback:value; }
        catch(NumberFormatException exception) { return fallback; }
    }
    private String validateInteger(String text,int min,int max,String label) {
        try { int number=Integer.parseInt(text);if(number>=min&&number<=max)return String.valueOf(number); }
        catch(NumberFormatException ignored) { }
        throw new ApiException(400,label+"须为"+min+"到"+max+"之间的整数");
    }
    private void put(String key,String label,String text) {
        jdbc.update("INSERT INTO sys_config(config_name,config_key,config_value,config_type,remark) SELECT ?,?,?,'Y','由系统设置统一维护' WHERE NOT EXISTS(SELECT 1 FROM sys_config WHERE config_key=?)",label,key,text,key);
        jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key=?",text,key);
    }
    private Map<String,String> snapshot(Set<String> keys) {
        var result=new LinkedHashMap<String,String>();
        jdbc.queryForList("SELECT config_key,config_value FROM sys_config WHERE config_key IN ("+String.join(",",java.util.Collections.nCopies(keys.size(),"?"))+")",keys.toArray())
                .forEach(row->{if(row.get("config_value")!=null)result.put(String.valueOf(row.get("config_key")),String.valueOf(row.get("config_value")));});
        return result;
    }
}
