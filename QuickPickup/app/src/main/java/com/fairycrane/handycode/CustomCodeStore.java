package com.fairycrane.handycode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * App-private storage for user supplied identity-code images.
 *
 * The original image bytes are kept intact so barcodes are not recompressed.
 * Nothing in this class reads from or writes to the network.
 */
public final class CustomCodeStore {
    public static final int MAX_CODES = 12;
    public static final int MAX_IMAGE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_NAME_CODE_POINTS = 24;
    public static final String DEFAULT_NAME = "我的身份码";

    private static final String IMAGE_SUFFIX = ".img";
    private static final String META_SUFFIX = ".meta";

    private final File root;

    public static final class Code {
        public final String id;
        public final String name;
        public final long addedAt;
        public final File imageFile;

        Code(String id, String name, long addedAt, File imageFile) {
            this.id = id;
            this.name = name;
            this.addedAt = addedAt;
            this.imageFile = imageFile;
        }
    }

    public CustomCodeStore(File root) {
        this.root = root;
    }

    public static boolean isValidId(String id) {
        if (id == null || id.length() != 32) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    public static String normalizeName(String value) {
        StringBuilder out = new StringBuilder();
        int count = 0;
        boolean pendingSpace = false;
        if (value != null) {
            for (int i = 0; i < value.length() && count < MAX_NAME_CODE_POINTS; ) {
                int cp = value.codePointAt(i);
                i += Character.charCount(cp);
                if (Character.isISOControl(cp) || Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                    pendingSpace = out.length() > 0;
                    continue;
                }
                if (pendingSpace && count < MAX_NAME_CODE_POINTS) {
                    out.append(' ');
                    count++;
                    pendingSpace = false;
                }
                if (count >= MAX_NAME_CODE_POINTS) break;
                out.appendCodePoint(cp);
                count++;
            }
        }
        return out.length() == 0 ? DEFAULT_NAME : out.toString();
    }

    public synchronized List<Code> list() {
        File[] files = root.listFiles();
        if (files == null) return Collections.emptyList();
        List<Code> codes = new ArrayList<>();
        for (File file : files) {
            String fileName = file.getName();
            if (!file.isFile() || !fileName.endsWith(IMAGE_SUFFIX)) continue;
            String id = fileName.substring(0, fileName.length() - IMAGE_SUFFIX.length());
            if (!isValidId(id)) continue;
            codes.add(readCode(id, file));
        }
        Collections.sort(codes, new Comparator<Code>() {
            @Override public int compare(Code left, Code right) {
                int byTime = Long.compare(right.addedAt, left.addedAt);
                return byTime != 0 ? byTime : left.id.compareTo(right.id);
            }
        });
        return Collections.unmodifiableList(codes);
    }

    public synchronized Code find(String id) {
        if (!isValidId(id)) return null;
        File image = imageFile(id);
        if (!image.isFile()) return null;
        return readCode(id, image);
    }

    public synchronized Code importImage(InputStream input, String suggestedName, long addedAt)
            throws IOException {
        if (input == null) throw new IOException("缺少图片输入");
        ensureRoot();
        if (list().size() >= MAX_CODES) throw new IOException("最多保存 " + MAX_CODES + " 个自定义身份码");

        String id = UUID.randomUUID().toString().replace("-", "");
        File temporary = new File(root, id + IMAGE_SUFFIX + ".tmp");
        File image = imageFile(id);
        long total = 0L;
        boolean moved = false;
        try {
            try (OutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_IMAGE_BYTES) {
                        throw new IOException("图片超过 " + (MAX_IMAGE_BYTES / 1024 / 1024) + " MB 限制");
                    }
                    output.write(buffer, 0, count);
                }
            }
            if (total == 0L) throw new IOException("图片为空");
            moveReplacing(temporary, image);
            moved = true;
            String name = normalizeName(suggestedName);
            long timestamp = addedAt > 0 ? addedAt : image.lastModified();
            writeMeta(id, name, timestamp);
            return new Code(id, name, timestamp, image);
        } catch (IOException | RuntimeException error) {
            // Do not leave a half-imported card behind if copying or metadata creation fails.
            if (!temporary.delete() && temporary.exists()) {
                // Best effort cleanup; the temporary suffix is ignored by list().
            }
            if (moved) {
                //noinspection ResultOfMethodCallIgnored
                image.delete();
                //noinspection ResultOfMethodCallIgnored
                metaFile(id).delete();
            }
            throw error;
        }
    }

    public synchronized boolean rename(String id, String newName) {
        if (!isValidId(id)) return false;
        File image = imageFile(id);
        if (!image.isFile()) return false;
        Code current = readCode(id, image);
        try {
            writeMeta(id, normalizeName(newName), current.addedAt);
            return true;
        } catch (IOException error) {
            return false;
        }
    }

    public synchronized boolean delete(String id) {
        if (!isValidId(id)) return false;
        boolean deleted = imageFile(id).delete();
        //noinspection ResultOfMethodCallIgnored
        metaFile(id).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(root, id + IMAGE_SUFFIX + ".tmp").delete();
        return deleted;
    }

    private void ensureRoot() throws IOException {
        if (root.isDirectory()) return;
        if (root.exists() || !root.mkdirs()) throw new IOException("无法创建本机身份码目录");
    }

    private File imageFile(String id) {
        return new File(root, id + IMAGE_SUFFIX);
    }

    private File metaFile(String id) {
        return new File(root, id + META_SUFFIX);
    }

    private Code readCode(String id, File image) {
        String name = DEFAULT_NAME;
        long addedAt = image.lastModified();
        File meta = metaFile(id);
        if (meta.isFile()) {
            try {
                byte[] bytes = Files.readAllBytes(meta.toPath());
                String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\\r?\\n", -1);
                if (lines.length > 0 && !lines[0].isEmpty()) {
                    byte[] decoded = Base64.getDecoder().decode(lines[0]);
                    name = normalizeName(new String(decoded, StandardCharsets.UTF_8));
                }
                if (lines.length > 1) {
                    long parsed = Long.parseLong(lines[1].trim());
                    if (parsed > 0L) addedAt = parsed;
                }
            } catch (IOException | RuntimeException ignored) {
                // A damaged metadata file must not hide the image. Fall back to a usable default.
            }
        }
        return new Code(id, name, addedAt, image);
    }

    private void writeMeta(String id, String name, long addedAt) throws IOException {
        String encoded = Base64.getEncoder().encodeToString(name.getBytes(StandardCharsets.UTF_8));
        byte[] bytes = (encoded + "\n" + addedAt + "\n").getBytes(StandardCharsets.UTF_8);
        File temporary = new File(root, id + META_SUFFIX + ".tmp");
        File target = metaFile(id);
        try {
            Files.write(temporary.toPath(), bytes);
            moveReplacing(temporary, target);
        } finally {
            if (temporary.exists()) {
                //noinspection ResultOfMethodCallIgnored
                temporary.delete();
            }
        }
    }

    private static void moveReplacing(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
