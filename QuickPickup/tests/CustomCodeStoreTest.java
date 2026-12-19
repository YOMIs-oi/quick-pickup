import com.fairycrane.handycode.CustomCodeStore;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/** Pure-JVM checks for local import, naming, persistence and limits. */
public final class CustomCodeStoreTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("quick-pickup-store-test").toFile();
        try {
            testNames();
            testImportRenameDelete(new File(base, "one"));
            testLimits(new File(base, "limits"));
            testDamagedMetadata(new File(base, "damaged"));
            System.out.println("PASS: CustomCodeStore " + checks + " local import/privacy checks");
        } finally {
            deleteRecursively(base);
        }
    }

    private static void testNames() {
        check(CustomCodeStore.DEFAULT_NAME.equals(CustomCodeStore.normalizeName(null)), "null name fallback");
        check(CustomCodeStore.DEFAULT_NAME.equals(CustomCodeStore.normalizeName(" \n\t ")), "blank name fallback");
        check("我的 身份码".equals(CustomCodeStore.normalizeName("  我的\n  身份码  ")), "whitespace normalization");
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 30; i++) longName.append('码');
        String limited = CustomCodeStore.normalizeName(longName.toString());
        check(limited.codePointCount(0, limited.length()) == CustomCodeStore.MAX_NAME_CODE_POINTS,
            "name length limit");
        check("码😀 到家".equals(CustomCodeStore.normalizeName("码😀\u0000 到家")), "emoji and control stripping");
    }

    private static void testImportRenameDelete(File dir) throws Exception {
        CustomCodeStore store = new CustomCodeStore(dir);
        check(store.list().isEmpty(), "missing directory lists nothing");

        byte[] firstBytes = {1, 2, 3, 4, 5};
        CustomCodeStore.Code first = store.importImage(new ByteArrayInputStream(firstBytes), " 第一张\n码 ", 1000L);
        check(CustomCodeStore.isValidId(first.id), "generated id is safe");
        check("第一张 码".equals(first.name), "imported name normalized");
        check(first.addedAt == 1000L, "added time retained");
        check(Arrays.equals(firstBytes, Files.readAllBytes(first.imageFile.toPath())), "original bytes preserved");

        CustomCodeStore.Code second = store.importImage(
            new ByteArrayInputStream(new byte[] {9, 8, 7}), "我的码 2", 2000L);
        List<CustomCodeStore.Code> before = store.list();
        check(before.size() == 2, "two images listed");
        check(second.id.equals(before.get(0).id), "newest image first");
        check(store.find(first.id) != null && store.find(first.id).name.equals("第一张 码"), "find by id");
        check(store.find("../../etc/passwd") == null, "path-like id rejected");

        check(store.rename(first.id, " 回家\t码 "), "rename succeeds");
        CustomCodeStore.Code renamed = store.find(first.id);
        check(renamed != null && "回家 码".equals(renamed.name), "renamed label persisted");
        check(renamed.addedAt == 1000L, "rename keeps added time");
        check(Arrays.equals(firstBytes, Files.readAllBytes(first.imageFile.toPath())), "rename keeps bytes");
        check(store.rename(null, "x") == false && store.rename("../../x", "x") == false, "unsafe rename rejected");

        check(store.delete(second.id), "delete succeeds");
        check(store.list().size() == 1, "deleted image disappears");
        check(store.find(second.id) == null, "deleted image not found");
        check(store.delete(second.id) == false, "deleting twice reports false");
    }

    private static void testLimits(File dir) throws Exception {
        CustomCodeStore store = new CustomCodeStore(dir);
        for (int i = 0; i < CustomCodeStore.MAX_CODES; i++) {
            store.importImage(new ByteArrayInputStream(new byte[] {(byte) i}), "码 " + i, 10L + i);
        }
        check(store.list().size() == CustomCodeStore.MAX_CODES, "card limit reached");
        boolean rejectedFull = false;
        try {
            store.importImage(new ByteArrayInputStream(new byte[] {99}), "extra", 5000L);
        } catch (IOException expected) {
            rejectedFull = true;
        }
        check(rejectedFull && store.list().size() == CustomCodeStore.MAX_CODES, "extra card rejected cleanly");

        File oversizeDir = new File(dir, "oversize");
        CustomCodeStore oversizeStore = new CustomCodeStore(oversizeDir);
        byte[] oversize = new byte[CustomCodeStore.MAX_IMAGE_BYTES + 1];
        boolean rejectedOversize = false;
        try {
            oversizeStore.importImage(new ByteArrayInputStream(oversize), "too big", 1L);
        } catch (IOException expected) {
            rejectedOversize = true;
        }
        check(rejectedOversize && oversizeStore.list().isEmpty(), "oversize image rejected");
        File[] leftovers = oversizeDir.listFiles();
        check(leftovers == null || leftovers.length == 0, "rejected import leaves no files");

        boolean rejectedEmpty = false;
        try {
            oversizeStore.importImage(new ByteArrayInputStream(new byte[0]), "empty", 1L);
        } catch (IOException expected) {
            rejectedEmpty = true;
        }
        check(rejectedEmpty && oversizeStore.list().isEmpty(), "empty image rejected");
    }

    private static void testDamagedMetadata(File dir) throws Exception {
        CustomCodeStore store = new CustomCodeStore(dir);
        CustomCodeStore.Code code = store.importImage(
            new ByteArrayInputStream(new byte[] {7, 7, 7}), "原名称", 42L);
        Files.write(new File(dir, code.id + ".meta").toPath(), "not-base64\n???".getBytes(StandardCharsets.UTF_8));
        CustomCodeStore.Code recovered = store.find(code.id);
        check(recovered != null && CustomCodeStore.DEFAULT_NAME.equals(recovered.name),
            "damaged metadata falls back to usable name");
        check(recovered != null && Arrays.equals(new byte[] {7, 7, 7},
            Files.readAllBytes(recovered.imageFile.toPath())), "damaged metadata preserves image");
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + label);
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
