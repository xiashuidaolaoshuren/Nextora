package com.nextora.workspace.cv;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CvFileStoreTest {
    @TempDir Path root;

    @Test
    void storesIndependentImmutableCopiesInTheOwnersNamespace() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        byte[] bytes = {0, 10, (byte) 0xff, 65};
        var store = new CvFileStore(root);
        UUID first = store.newKey();
        UUID second = store.newKey();
        assertThat(first).isNotEqualTo(second);

        try (var upload = store.stage(owner, 7, first, new ByteArrayInputStream(bytes))) {
            assertThat(upload.path()).startsWith(root.resolve(owner.toString()).resolve("7"));
            assertThat(Files.readAllBytes(upload.path())).isEqualTo(bytes);
            upload.place();
        }
        try (var upload = store.stage(owner, 7, second, new ByteArrayInputStream(bytes))) {
            upload.place();
        }
        try (var collision = store.stage(owner, 7, first, new ByteArrayInputStream(new byte[]{1}))) {
            assertThatThrownBy(collision::place).isInstanceOf(java.io.IOException.class);
        }
        assertThat(Files.readAllBytes(store.original(owner, 7, first))).isEqualTo(bytes);
        assertThat(Files.readAllBytes(store.original(owner, 7, second))).isEqualTo(bytes);
        assertThat(store.original(other, 7, first)).doesNotExist();
    }
}
