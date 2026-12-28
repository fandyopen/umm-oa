package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.encrypt.TextEncryptor;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

/** Only the administrator-defined initial password template has a display copy. */
@Component
class InitialPasswordDisplay {
    private final Path keyFile;

    InitialPasswordDisplay(@Value("${app.settings.password-key-file:${user.home}/.umm-oa/initial-password.key}") String path) {
        keyFile = Path.of(path).toAbsolutePath();
    }

    String encrypt(String password, String hash) {
        try {
            if (Files.notExists(keyFile)) createKey();
            return encryptor(hash).encrypt(password);
        } catch (IOException | IllegalStateException e) {
            throw new ApiException(500, "默认密码加密失败，请检查服务端密钥文件及其权限");
        }
    }

    private void createKey() throws IOException {
        Files.createDirectories(keyFile.getParent());
        // The temporary file is owner-only on POSIX. Publish only a complete key, without replacing an existing one.
        Path pending = Files.createTempFile(keyFile.getParent(), ".initial-password-", ".tmp");
        try {
            Files.write(pending, KeyGenerators.secureRandom(32).generateKey());
            Files.move(pending, keyFile);
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    String decrypt(String encrypted, String hash) {
        try {
            return encryptor(hash).decrypt(encrypted);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(409, "当前服务无法显示该默认密码，请检查密钥或重新设置默认密码");
        }
    }

    private TextEncryptor encryptor(String hash) throws IOException {
        byte[] key = Files.readAllBytes(keyFile);
        if (key.length != 32) throw new IOException("Invalid initial password key");
        // Bind the authenticated ciphertext to the active hash. An older server may update only the hash.
        var hex = HexFormat.of();
        return Encryptors.delux(hex.formatHex(key), hex.formatHex(hash.getBytes(StandardCharsets.UTF_8)));
    }
}
