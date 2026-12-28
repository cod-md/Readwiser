package com.codmd.readwiser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ReadwiserCoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void libraryReaderParsesReadestSchemaAndSkipsDeletedAndInk() throws Exception {
        File booksDir = tmp.newFolder("Readest", "Books");
        String libraryJson = "["
                + "{\"hash\":\"h1\",\"title\":\"Deep Work\",\"author\":\"Cal Newport\"},"
                + "{\"hash\":\"h2\",\"title\":\"Deleted Book\",\"author\":\"Nobody\",\"deletedAt\":1700000000}"
                + "]";
        writeFile(new File(booksDir, "library.json"), libraryJson);

        File h1Dir = new File(booksDir, "h1");
        assertTrue(h1Dir.mkdirs());
        String configJson = "{\"booknotes\":["
                + "{\"id\":\"n1\",\"type\":\"annotation\",\"text\":\"Focus without distraction.\",\"note\":\"Core thesis\",\"color\":\"yellow\",\"page\":14,\"createdAt\":1000,\"updatedAt\":1000},"
                + "{\"id\":\"n2\",\"type\":\"excerpt\",\"text\":\"Clarity about what matters.\",\"color\":\"blue\",\"page\":42,\"createdAt\":2000,\"updatedAt\":2000},"
                + "{\"id\":\"n3\",\"type\":\"annotation\",\"text\":\"Deleted note\",\"deletedAt\":1700000001},"
                + "{\"id\":\"n4\",\"type\":\"ink\",\"ink\":[{\"points\":[]}]} ,"
                + "{\"id\":\"n5\",\"type\":\"form\",\"text\":\"Field value\"}"
                + "]}";
        writeFile(new File(h1Dir, "config.json"), configJson);

        HighlightModels.LibrarySnapshot snap = ReadestLibraryReader.readLibraryFromDir(booksDir);
        assertEquals(1, snap.books.size());
        assertEquals("Deep Work", snap.books.get(0).title);
        assertEquals(2, snap.totalHighlights());
        assertEquals("n1", snap.books.get(0).highlights.get(0).id);
        assertEquals("Core thesis", snap.books.get(0).highlights.get(0).note);
        assertEquals(42, snap.books.get(0).highlights.get(1).page);
    }

    @Test
    public void fingerprintChangesOnlyWhenContentChanges() {
        HighlightModels.LibrarySnapshot a = new HighlightModels.LibrarySnapshot(1000L, "");
        HighlightModels.BookInfo ba = new HighlightModels.BookInfo("b1", "Book", "Author");
        ba.highlights.add(new HighlightModels.HighlightItem(
                "b1", "Book", "Author", "1", "annotation", "Quote", "", "yellow", "highlight", 1, "", 10, 10));
        a.books.add(ba);

        HighlightModels.LibrarySnapshot b = new HighlightModels.LibrarySnapshot(9999L, "/other");
        HighlightModels.BookInfo bb = new HighlightModels.BookInfo("b1", "Book", "Author");
        bb.highlights.add(new HighlightModels.HighlightItem(
                "b1", "Book", "Author", "1", "annotation", "Quote", "", "yellow", "highlight", 1, "", 10, 10));
        b.books.add(bb);

        assertEquals(ReadestLibraryReader.computeFingerprint(a), ReadestLibraryReader.computeFingerprint(b));

        bb.highlights.add(new HighlightModels.HighlightItem(
                "b1", "Book", "Author", "2", "annotation", "New quote", "", "blue", "highlight", 5, "", 20, 20));
        assertNotEquals(ReadestLibraryReader.computeFingerprint(a), ReadestLibraryReader.computeFingerprint(b));
    }

    @Test
    public void trustedOriginCheckAcceptsTauriAndRejectsSpoofedHosts() {
        assertTrue(ReadwiserBridge.isTrustedOriginUrl("http://tauri.localhost/library"));
        assertTrue(ReadwiserBridge.isTrustedOriginUrl("https://tauri.localhost/reader?ids=123"));
        assertTrue(ReadwiserBridge.isTrustedOriginUrl("tauri://localhost/"));
        assertTrue(ReadwiserBridge.isTrustedOriginUrl("http://localhost:3000/library"));
        assertFalse(ReadwiserBridge.isTrustedOriginUrl("http://tauri.localhost.evil.com/"));
        assertFalse(ReadwiserBridge.isTrustedOriginUrl("http://evil.tauri.localhost/"));
        assertFalse(ReadwiserBridge.isTrustedOriginUrl("https://example.com"));
        assertFalse(ReadwiserBridge.isTrustedOriginUrl("about:blank"));
        assertFalse(ReadwiserBridge.isTrustedOriginUrl(""));
    }

    @Test
    public void baseUrlNormalizationStripsTrailingSlashes() {
        assertEquals("https://rw.example.workers.dev",
                ReadestConfigStore.normalizeBaseUrl(" https://rw.example.workers.dev/// "));
        assertEquals("", ReadestConfigStore.normalizeBaseUrl(null));
    }

    @Test
    public void sqlSplitterStripsCommentsAndKeepsStatements() {
        String sql = "-- header comment\n"
                + "/* block\ncomment */\n"
                + "CREATE TABLE IF NOT EXISTS a (id TEXT PRIMARY KEY); -- trailing\n"
                + "CREATE TABLE IF NOT EXISTS b (note TEXT DEFAULT 'x--y');\n"
                + "CREATE INDEX IF NOT EXISTS idx_a ON a(id);\n";
        java.util.List<String> stmts = CloudflareProvisioner.splitSqlStatements(sql);
        assertEquals(3, stmts.size());
        assertTrue(stmts.get(0).startsWith("CREATE TABLE IF NOT EXISTS a"));
        assertTrue(stmts.get(1).contains("'x--y'"));
        assertTrue(stmts.get(2).startsWith("CREATE INDEX IF NOT EXISTS idx_a"));
    }

    @Test
    public void workerMultipartContainsMetadataBindingsAndModule() throws Exception {
        byte[] payload = CloudflareProvisioner.buildWorkerUploadMultipart(
                "testBoundary", "export default { fetch() {} };", "db-uuid-123", "secret-xyz", false);
        String body = new String(payload, StandardCharsets.UTF_8);
        assertTrue(body.contains("name=\"metadata\""));
        assertTrue(body.contains("\"main_module\":\"index.js\""));
        assertTrue(body.contains("\"type\":\"d1\""));
        assertTrue(body.contains("\"id\":\"db-uuid-123\""));
        assertTrue(body.contains("\"type\":\"secret_text\""));
        assertTrue(body.contains("\"name\":\"API_KEY\""));
        assertTrue(body.contains("Content-Type: application/javascript+module"));
        assertTrue(body.contains("export default { fetch() {} };"));
        assertFalse(body.contains("\"type\":\"send_email\""));
    }

    private static void writeFile(File file, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
