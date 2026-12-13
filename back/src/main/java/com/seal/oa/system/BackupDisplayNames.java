package com.seal.oa.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;

final class BackupDisplayNames {
    private final Path file;
    private final ObjectMapper json;

    BackupDisplayNames(Path directory, ObjectMapper json) {
        this.file = directory.resolve(".backup-display-names.json");
        this.json = json;
    }

    synchronized String get(String name) {
        return read().getOrDefault(name, name);
    }

    synchronized void update(String name, String displayName) {
        String normalized = displayName == null ? "" : displayName.trim();
        if (normalized.isEmpty() || normalized.length() > 100 || normalized.chars().anyMatch(Character::isISOControl))
            throw new ApiException(400, "版本名称不能为空且不能超过100个字符");
        Map<String, String> names = read();
        if (normalized.equals(name)) names.remove(name);
        else names.put(name, normalized);
        write(names);
    }

    synchronized void remove(Iterable<String> removedNames) {
        Map<String, String> names = read();
        boolean changed = false;
        for (String name : removedNames) changed |= names.remove(name) != null;
        if (changed) write(names);
    }

    private Map<String, String> read() {
        if (!Files.isRegularFile(file) || Files.isSymbolicLink(file)) return new LinkedHashMap<>();
        try {
            Map<String, String> values = json.readValue(Files.readString(file), new TypeReference<>() {});
            return values == null ? new LinkedHashMap<>() : new LinkedHashMap<>(values);
        } catch (IOException exception) {
            throw new ApiException(500, "读取备份版本名称失败");
        }
    }

    private void write(Map<String, String> names) {
        Path temporary = null;
        try {
            if (names.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            temporary = Files.createTempFile(file.getParent(), ".backup-display-names-", ".tmp");
            Files.writeString(temporary, json.writeValueAsString(names), StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new ApiException(500, "保存备份版本名称失败");
        } finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
        }
    }
}
