package com.nextora.workspace.cv;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.function.BiPredicate;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

/** Private storage; callers use server-issued keys, never display filenames. */
@Component
class CvFileStore {
    static final int MAX_BYTES = 10 * 1024 * 1024;
    static final class SizeLimit extends IOException {}
    private final Path root;

    @Autowired
    CvFileStore(@Value("${nextora.cv.root:${user.home}/.nextora/cv}") String root) {
        this(Path.of(root));
    }

    CvFileStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    UUID newKey() {
        return UUID.randomUUID();
    }

    Path original(UUID owner, long epoch, UUID key) throws IOException {
        Path dir = namespace(owner, epoch);
        Path path = dir.resolve(key + ".cv");
        if (Files.isSymbolicLink(path)) {
            throw new IOException("Invalid CV storage entry");
        }
        return path;
    }

    StagedUpload stage(UUID owner, long epoch, UUID key, InputStream source) throws IOException {
        Path target = original(owner, epoch, key);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "upload-", ".part");
        try (var out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[16 * 1024];
            int total = 0;
            for (int n; (n = source.read(buffer)) != -1; ) {
                total += n;
                if (total > MAX_BYTES) throw new SizeLimit();
                out.write(buffer, 0, n);
            }
            return new StagedUpload(temp, target);
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    void remove(UUID owner, long epoch, UUID key) throws IOException {
        Path file = original(owner, epoch, key);
        try {
            if (!Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile()) {
                throw new IOException("Invalid CV storage entry");
            }
            Files.deleteIfExists(file);
        } catch (NoSuchFileException e) {
            // A previous cleanup may have removed the original before the final transaction.
        }
    }

    byte[] read(UUID owner, long epoch, UUID key) throws IOException {
        Path file = original(owner, epoch, key);
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("CV file unavailable");
        try (var channel = FileChannel.open(file, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            long size = channel.size();
            if (size <= 0 || size > MAX_BYTES) throw new IOException("Invalid CV file size");
            var buffer = ByteBuffer.allocate((int) size);
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) throw new IOException("Incomplete CV file");
            }
            return buffer.array();
        }
    }

    /** Removes everything app-managed under this owner's namespace, without following links. */
    boolean sweepOwner(UUID owner) throws IOException {
        Path ownerDir = root.resolve(owner.toString());
        BasicFileAttributes ownerAttrs = attributesOrNull(ownerDir);
        if (ownerAttrs == null) return true;
        if (ownerAttrs.isSymbolicLink() || !ownerAttrs.isDirectory()) {
            Files.deleteIfExists(ownerDir);
            return attributesOrNull(ownerDir) == null;
        }
        Files.walkFileTree(ownerDir, new java.nio.file.SimpleFileVisitor<Path>() {
            @Override
            public java.nio.file.FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.deleteIfExists(dir);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        return attributesOrNull(ownerDir) == null;
    }

    private static BasicFileAttributes attributesOrNull(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    void reconcile(UUID owner, BiPredicate<Long, UUID> referenced) throws IOException {
        Path ownerDir = namespace(owner, 0).getParent();
        if (!Files.exists(ownerDir, NOFOLLOW_LINKS)) return;
        try (var epochs = Files.newDirectoryStream(ownerDir)) {
            for (Path path : epochs) {
                if (!Files.isDirectory(path, NOFOLLOW_LINKS)) continue;
                long epoch;
                try {
                    epoch = Long.parseLong(path.getFileName().toString());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (epoch < 0 || !path.getFileName().toString().equals(Long.toString(epoch))) continue;
                try (var entries = Files.newDirectoryStream(path)) {
                    for (Path entry : entries) {
                        if (!Files.isRegularFile(entry, NOFOLLOW_LINKS)) continue;
                        String name = entry.getFileName().toString();
                        if (name.startsWith("upload-") && name.endsWith(".part")) {
                            Files.deleteIfExists(entry);
                        } else if (name.length() == 39 && name.endsWith(".cv")) {
                            UUID key;
                            try {
                                key = UUID.fromString(name.substring(0, 36));
                            } catch (IllegalArgumentException e) {
                                continue;
                            }
                            if (name.equals(key + ".cv") && !referenced.test(epoch, key)) Files.deleteIfExists(entry);
                        }
                    }
                }
            }
        }
    }

    private Path namespace(UUID owner, long epoch) throws IOException {
        Path dir = root.resolve(owner.toString()).resolve(Long.toString(epoch));
        // The root is private to this instance. Never follow a link underneath it.
        for (Path p : new Path[]{root, dir.getParent(), dir}) {
            if (Files.exists(p, NOFOLLOW_LINKS) && !Files.isDirectory(p, NOFOLLOW_LINKS)) {
                throw new IOException("Invalid CV storage directory");
            }
        }
        return dir;
    }

    final class StagedUpload implements AutoCloseable {
        private final Path path;
        private final Path target;

        private StagedUpload(Path path, Path target) {
            this.path = path;
            this.target = target;
        }

        Path path() {
            return path;
        }

        void place() throws IOException {
            // ATOMIC_MOVE alone does not promise no-replace semantics. All placements in
            // this single-instance store go through the same monitor.
            synchronized (CvFileStore.this) {
                if (Files.exists(target, NOFOLLOW_LINKS)) {
                    throw new FileAlreadyExistsException("CV storage key already in use");
                }
                Files.move(path, target, ATOMIC_MOVE);
            }
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(path);
        }
    }
}
