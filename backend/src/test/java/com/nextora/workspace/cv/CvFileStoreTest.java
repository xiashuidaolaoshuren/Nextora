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
    void ownerSweepRemovesEveryEpochPartialAndOrphanWithoutTouchingAnotherOwner() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var store = new CvFileStore(root);
        try (var first = store.stage(owner, 2, store.newKey(), new ByteArrayInputStream(new byte[]{7}))) {
            first.place();
        }
        try (var old = store.stage(owner, 1, store.newKey(), new ByteArrayInputStream(new byte[]{8}))) {
            old.place();
        }
        Path oldDir = root.resolve(owner.toString()).resolve("1");
        Files.writeString(oldDir.resolve("upload-interrupted.part"), "partial");
        Files.write(oldDir.resolve(UUID.randomUUID() + ".cv"), new byte[]{9});
        Path foreign;
        try (var kept = store.stage(other, 1, store.newKey(), new ByteArrayInputStream(new byte[]{10}))) {
            kept.place();
            foreign = store.original(other, 1, store.newKey());
        }
        Path foreignDir = Files.createDirectories(root.resolve(other.toString()).resolve("1"));
        foreign = foreignDir.resolve(UUID.randomUUID() + ".cv");
        Files.write(foreign, new byte[]{11});

        assertThat(store.sweepOwner(owner)).isTrue();
        assertThat(root.resolve(owner.toString())).doesNotExist();
        assertThat(foreign).exists();
        assertThat(store.sweepOwner(owner)).isTrue();
    }

    @Test
    void ownerSweepNeverFollowsALinkOutOfItsNamespace() throws Exception {
        UUID owner = UUID.randomUUID();
        var store = new CvFileStore(root);
        Path outside = Files.createDirectories(root.resolve("outside"));
        Path sentinel = outside.resolve("keep.cv");
        Files.writeString(sentinel, "foreign content");
        Path ownerDir = Files.createDirectories(root.resolve(owner.toString()));
        try {
            Files.createSymbolicLink(ownerDir.resolve("link"), outside);
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException e) {
            org.junit.jupiter.api.Assumptions.abort("Symbolic links are unavailable on this filesystem");
        }
        assertThat(store.sweepOwner(owner)).isTrue();
        assertThat(ownerDir).doesNotExist();
        assertThat(sentinel).exists();
        assertThat(Files.readString(sentinel)).isEqualTo("foreign content");
    }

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
