package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Personal settings always operate on the authenticated account. */
@RestController
@RequestMapping("/system/user/profile")
public class UserProfileController {
    private final JdbcTemplate jdbc;
    private final SystemService users;
    private final PasswordEncoder passwords;
    private final Path uploadRoot;

    public UserProfileController(JdbcTemplate jdbc, SystemService users, PasswordEncoder passwords,
                                 @Value("${app.upload-dir:./data/uploads}") String uploadDir) {
        this.jdbc = jdbc;
        this.users = users;
        this.passwords = passwords;
        this.uploadRoot = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    @GetMapping
    public Map<String, Object> profile() {
        return ApiResult.ok(users.userDetails(users.requireCurrentUser()));
    }

    @PutMapping
    @Transactional
    public Map<String, Object> update(@RequestBody Map<String, Object> body) {
        if (!Set.of("nickName", "phonenumber", "email", "sex").containsAll(body.keySet()))
            throw new ApiException(400, "个人设置只能修改本人的姓名、手机、邮箱和性别");
        var user = users.requireCurrentUser();
        String name = field(body, "nickName", user.nickname());
        String phone = field(body, "phonenumber", user.phoneNumber());
        String email = field(body, "email", user.email());
        String sex = field(body, "sex", user.sex());
        if (name.isEmpty() || name.length() > 64) throw new ApiException(400, "姓名必填且不能超过64字");
        if (!phone.isEmpty() && !phone.matches("\\+?[0-9]{6,20}")) throw new ApiException(400, "手机号码格式错误");
        if (email.length() > 128 || (!email.isEmpty() && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))
            throw new ApiException(400, "邮箱格式错误");
        if (!Set.of("0", "1", "2").contains(sex)) throw new ApiException(400, "性别须为男、女或未知");
        if (!phone.isEmpty() && !phone.equals(user.phoneNumber()) && jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user WHERE user_id<>? AND (phonenumber=? OR user_name=?)",
                Integer.class, user.userId(), phone, phone) > 0)
            throw new ApiException(400, "该手机号已被其他成员使用");
        jdbc.update("UPDATE sys_user SET nick_name=?,phonenumber=?,email=?,sex=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE user_id=? AND tenant_id=? AND del_flag='0'",
                name, phone, email, sex, user.username(), user.userId(), user.tenantId());
        return profile();
    }

    @PutMapping("/updatePwd")
    public Map<String, Object> password(@RequestBody Map<String, String> body) {
        var user = users.requireCurrentUser();
        String oldPassword = body.getOrDefault("oldPassword", "");
        String newPassword = body.getOrDefault("newPassword", "");
        if (oldPassword == null || !users.passwordMatches(user, oldPassword)) throw new ApiException(400, "旧密码不正确");
        if (newPassword == null || !newPassword.matches("^(?![0-9]+$)(?![a-zA-Z]+$)(?![^0-9a-zA-Z]+$)[^\\p{IsHan}\\s]{6,20}$"))
            throw new ApiException(400, "新密码须为6-20位，包含字母、数字、符号中的至少两种，不能包含中文或空格");
        if (users.passwordMatches(user, newPassword)) throw new ApiException(400, "新密码不能与旧密码相同");
        int changed = jdbc.update("UPDATE sys_user SET password=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE user_id=? AND password=?",
                passwords.encode(newPassword), user.username(), user.userId(), user.password());
        if (changed != 1) throw new ApiException(409, "密码已变化，请重新登录后重试");
        return ApiResult.ok();
    }

    @PostMapping("/avatar")
    public Map<String, Object> avatar(@RequestParam("avatarfile") MultipartFile file) {
        var user = users.requireCurrentUser();
        if (file.isEmpty() || file.getSize() > 2 * 1024 * 1024) throw new ApiException(400, "请选择不超过2MB的图片");
        try (var input = ImageIO.createImageInputStream(file.getInputStream())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ApiException(400, "头像须为有效的PNG或JPEG图片");
            var reader = readers.next();
            java.awt.image.BufferedImage image;
            try {
                reader.setInput(input);
                if (!Set.of("png", "jpeg", "jpg").contains(reader.getFormatName().toLowerCase(java.util.Locale.ROOT)))
                    throw new ApiException(400, "头像须为有效的PNG或JPEG图片");
                if (reader.getWidth(0) > 4096 || reader.getHeight(0) > 4096) throw new ApiException(400, "头像尺寸不能超过4096像素");
                image = reader.read(0);
            } finally {
                reader.dispose();
            }
            Path directory = uploadRoot.resolve("avatars");
            Files.createDirectories(directory);
            String name = UUID.randomUUID() + ".png";
            ImageIO.write(image, "png", directory.resolve(name).toFile());
            String url = "/profile/avatars/" + name;
            jdbc.update("UPDATE sys_user SET avatar=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE user_id=?", url, user.username(), user.userId());
            var result = ApiResult.ok();
            result.put("imgUrl", url);
            return result;
        } catch (IOException exception) {
            throw new ApiException(400, "头像读取或保存失败，请重新选择图片后重试");
        }
    }

    private String field(Map<String, Object> body, String key, String previous) {
        Object value = body.containsKey(key) ? body.get(key) : previous;
        return value == null ? "" : String.valueOf(value).trim();
    }
}
