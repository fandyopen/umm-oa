package com.seal.oa.system;
import com.seal.oa.auth.*;
import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:library_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1","app.shared-files-dir=./.project-space-test-target/library-files","logging.level.root=WARN"})
@AutoConfigureMockMvc @Transactional
class LibraryIntegrationTest {
    @Autowired SharedFileService files;@Autowired JdbcTemplate jdbc;@Autowired JwtService jwt;@Autowired MockMvc mvc;@Autowired LibraryMigration migration;
    @BeforeEach void auth(){AuthContext.set(new AuthContext.CurrentUser(1L,"13610316814"));}
    @AfterEach void clear(){AuthContext.clear();}
    long category(String key){return jdbc.queryForObject("SELECT id FROM oa_shared_category WHERE tenant_id=1 AND category_key=?",Long.class,key);}
    @Test void libraryIsAnIndependentRootWithTheRequestedHierarchy()throws Exception{
        assertEquals(0,jdbc.queryForObject("SELECT parent_id FROM sys_module WHERE module_id=341720",Integer.class));assertEquals("/library",jdbc.queryForObject("SELECT path FROM sys_module WHERE module_id=341720",String.class));
        assertEquals(category("banking-invoice"),jdbc.queryForObject("SELECT parent_id FROM oa_shared_category WHERE id=?",Long.class,category("bank-info")));
        assertEquals(category("contracts"),jdbc.queryForObject("SELECT parent_id FROM oa_shared_category WHERE id=?",Long.class,category("payroll-service")));
        assertEquals(List.of("转移外包","岗位外包","代理招聘","代发薪资","其他模板"),jdbc.queryForList("SELECT name FROM oa_shared_category WHERE parent_id=? ORDER BY sort_no,id",String.class,category("contracts")));
        int before=files.categories().size();migration.run(null);assertEquals(before,files.categories().size());
    }
    @Test void uploadMoveReplaceAndDownloadKeepOneFileIdentity(){
        long id=((Number)files.upload(new MockMultipartFile("file","license.pdf","application/pdf",new byte[]{1,2,3}),category("bank-info"),"开户文件").get("id")).longValue();
        files.metadata(id,category("invoice-info"),"开票说明");assertEquals("开票说明",files.list().stream().filter(f->((Number)f.get("id")).longValue()==id).findFirst().orElseThrow().get("remark"));
        files.replace(id,new MockMultipartFile("file","new-license.pdf","application/pdf",new byte[]{4,5}),category("invoice-info"),"新版");
        var row=files.list().stream().filter(f->((Number)f.get("id")).longValue()==id).findFirst().orElseThrow();assertEquals("new-license.pdf",row.get("originalName"));assertEquals(2,((Number)row.get("fileSize")).intValue());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM oa_shared_file",Integer.class));assertEquals(200,files.download(id).getStatusCode().value());
    }
    @Test void categoriesCannotBecomeCyclicOrDeleteOccupiedFolders(){
        assertThrows(ApiException.class,()->files.category(category("company"),Map.of("name","公司","parentId",category("bank-info"))));
        assertThrows(ApiException.class,()->files.removeCategory(category("company")));
        files.upload(new MockMultipartFile("file","x.txt","text/plain",new byte[]{1}),category("company-intro"),"");assertThrows(ApiException.class,()->files.removeCategory(category("company-intro")));
    }
    @Test void uploadedActiveContentCannotBeOpenedInline(){
        long id=((Number)files.upload(new MockMultipartFile("file","page.html","text/html","<script>alert(1)</script>".getBytes()),category("company-intro"),"").get("id")).longValue();
        var response=files.content(id,true);
        assertEquals("application/octet-stream",response.getHeaders().getContentType().toString());
        assertTrue(response.getHeaders().getContentDisposition().isAttachment());
    }
    @Test void libraryMutationStillRequiresConfiguredPermissions()throws Exception{
        jdbc.update("INSERT INTO sys_role(role_id,role_name,role_key,data_scope) VALUES(99755,'资料只读','library_reader','5')");jdbc.update("INSERT INTO sys_user(user_id,tenant_id,dept_id,user_name,nick_name,password,status,del_flag) VALUES(99755,1,325,'library-reader','资料读者','test','0','0')");jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(99755,99755)");jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(99755,341722)");jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) VALUES(99755,341722,'download')");
        AuthContext.clear();String token="Bearer "+jwt.createToken(99755L,"library-reader");mvc.perform(get("/system/shared-files/categories").header("Authorization",token)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(post("/system/shared-files/categories").header("Authorization",token).contentType("application/json").content("{\"name\":\"不允许\"}")).andExpect(jsonPath("$.code").value(403));
    }
}
