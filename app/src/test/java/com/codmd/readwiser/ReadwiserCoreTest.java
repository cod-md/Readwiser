package com.codmd.readwiser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ReadwiserCoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void configRoundTripsJson() {
        ReadwiserConfig cfg = new ReadwiserConfig();
        cfg.enabled = true;
        cfg.recipientEmail = "reader@example.com";
        cfg.smtpHost = "smtp.example.com";
        cfg.smtpPort = 587;
        cfg.smtpSecurity = ReadwiserConfig.SEC_STARTTLS;
        cfg.scheduleTimes = Arrays.asList("07:30", "21:00");
        cfg.digestMode = ReadwiserConfig.MODE_SELECTED_ONLY;
        cfg.selectedBookHashes = new LinkedHashSet<>(Collections.singletonList("abc123"));
        cfg.selectedHighlightIds = new LinkedHashSet<>(Collections.singletonList("abc123::note1"));
        cfg.ensureSyncToken();

        ReadwiserConfig restored = ReadwiserConfig.fromJsonString(cfg.toJsonString());
        assertTrue(restored.enabled);
        assertEquals("reader@example.com", restored.recipientEmail);
        assertEquals(587, restored.smtpPort);
        assertEquals(ReadwiserConfig.SEC_STARTTLS, restored.smtpSecurity);
        assertEquals(Arrays.asList("07:30", "21:00"), restored.scheduleTimes);
        assertEquals(ReadwiserConfig.MODE_SELECTED_ONLY, restored.digestMode);
        assertTrue(restored.selectedBookHashes.contains("abc123"));
        assertTrue(restored.selectedHighlightIds.contains("abc123::note1"));
        assertEquals(cfg.syncToken, restored.syncToken);
    }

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
    public void selectorHonorsSpecificSelectionAndAntiRepeatCycle() {
        HighlightModels.LibrarySnapshot snap = new HighlightModels.LibrarySnapshot(1000L, "");
        HighlightModels.BookInfo b1 = new HighlightModels.BookInfo("b1", "Book One", "Author A");
        b1.highlights.add(new HighlightModels.HighlightItem(
                "b1", "Book One", "Author A", "1", "annotation", "Quote 1", "", "yellow", "highlight", 1, "", 10, 10));
        b1.highlights.add(new HighlightModels.HighlightItem(
                "b1", "Book One", "Author A", "2", "annotation", "Quote 2", "My note", "green", "highlight", 2, "", 20, 20));
        snap.books.add(b1);

        // Selected only mode
        ReadwiserConfig cfg = new ReadwiserConfig();
        cfg.digestMode = ReadwiserConfig.MODE_SELECTED_ONLY;
        cfg.selectedHighlightIds.add("b1::2");
        cfg.maxPerEmail = 5;
        HighlightSelector.DigestState state = new HighlightSelector.DigestState();

        List<HighlightModels.HighlightItem> picked = HighlightSelector.selectForDigest(snap, cfg, state, new Random(1));
        assertEquals(1, picked.size());
        assertEquals("2", picked.get(0).id);

        // Random + avoidRepeats cycles through all before repeating
        cfg.digestMode = ReadwiserConfig.MODE_RANDOM;
        cfg.maxPerEmail = 1;
        cfg.avoidRepeats = true;
        List<HighlightModels.HighlightItem> first = HighlightSelector.selectForDigest(snap, cfg, state, new Random(42));
        HighlightSelector.markSent(state, first, "2026-12-28_08:00", 100L);
        List<HighlightModels.HighlightItem> second = HighlightSelector.selectForDigest(snap, cfg, state, new Random(42));
        assertFalse(first.get(0).id.equals(second.get(0).id));
        HighlightSelector.markSent(state, second, "2026-12-28_20:00", 200L);
        // After full cycle, resets and selects again
        List<HighlightModels.HighlightItem> third = HighlightSelector.selectForDigest(snap, cfg, state, new Random(42));
        assertEquals(1, third.size());
    }

    @Test
    public void formatterEscapesHtmlAndBuildsSubject() {
        ReadwiserConfig cfg = new ReadwiserConfig();
        cfg.subjectTemplate = "Digest ({count}) — {books}";
        HighlightModels.HighlightItem item = new HighlightModels.HighlightItem(
                "b1", "Art & <Science>", "Author", "1", "annotation",
                "x < y & \"quoted\"", "note > 0", "blue", "highlight", 7, "", 1, 1);

        EmailFormatter.FormattedEmail email = EmailFormatter.formatDigest(cfg, Collections.singletonList(item));
        assertEquals("Digest (1) — Art & <Science>", email.subject);
        assertTrue(email.html.contains("Art &amp; &lt;Science&gt;"));
        assertTrue(email.html.contains("x &lt; y &amp; &quot;quoted&quot;"));
        assertTrue(email.plainText.contains("x < y & \"quoted\""));
    }

    @Test
    public void scheduleComputesNextTriggerCorrectly() {
        Calendar base = Calendar.getInstance();
        base.set(2026, Calendar.DECEMBER, 28, 10, 0, 0);
        base.set(Calendar.MILLISECOND, 0);

        ScheduleHelper.NextTrigger next = ScheduleHelper.computeNextTrigger(
                base.getTimeInMillis(),
                Arrays.asList("08:00", "18:30"),
                new LinkedHashSet<>(Arrays.asList(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY))
        );
        assertNotNull(next);
        assertEquals("18:30", next.timeLabel);
        assertTrue(next.triggerAtMs > base.getTimeInMillis());
    }

    @Test
    public void mimeMessageIncludesUtf8MultipartHeaders() {
        EmailFormatter.FormattedEmail email = new EmailFormatter.FormattedEmail(
                "Readwiser — «اقتباس»",
                "Hello world",
                "<p>Hello world</p>"
        );
        String mime = SmtpClient.buildMimeMessage("Readwiser", "a@example.com", "b@example.com", email);
        assertTrue(mime.contains("Subject: =?UTF-8?B?"));
        assertTrue(mime.contains("Content-Type: multipart/alternative;"));
        assertTrue(mime.contains("Content-Type: text/plain; charset=UTF-8"));
        assertTrue(mime.contains("Content-Type: text/html; charset=UTF-8"));
    }

    private static void writeFile(File file, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
