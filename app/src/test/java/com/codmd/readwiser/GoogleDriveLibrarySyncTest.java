package com.codmd.readwiser;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GoogleDriveLibrarySyncTest {

    @Test
    public void mergeLibraryJsonUnionsBooksAndRespectsNewerTimestampAndTombstones() throws Exception {
        String local = "["
                + "{\"hash\":\"a\",\"title\":\"Book A Old\",\"updatedAt\":100},"
                + "{\"hash\":\"b\",\"title\":\"Book B Local\",\"updatedAt\":200},"
                + "{\"hash\":\"c\",\"title\":\"Book C Live\",\"updatedAt\":300}"
                + "]";
        String remote = "["
                + "{\"hash\":\"a\",\"title\":\"Book A New\",\"updatedAt\":500},"
                + "{\"hash\":\"c\",\"title\":\"Book C Deleted\",\"updatedAt\":300,\"deletedAt\":900},"
                + "{\"hash\":\"d\",\"title\":\"Book D Remote\",\"updatedAt\":150}"
                + "]";

        GoogleDriveLibrarySync.MergeResult res = GoogleDriveLibrarySync.mergeLibraryJson(local, remote);
        assertTrue(res.localChanged);
        assertTrue(res.remoteChanged);

        JSONArray arr = new JSONArray(res.mergedJson);
        assertEquals(4, arr.length());
        assertEquals("Book A New", findByField(arr, "hash", "a").getString("title"));
        assertEquals("Book B Local", findByField(arr, "hash", "b").getString("title"));
        assertEquals(900L, findByField(arr, "hash", "c").getLong("deletedAt"));
        assertEquals("Book D Remote", findByField(arr, "hash", "d").getString("title"));
    }

    @Test
    public void mergeConfigJsonTakesNewerProgressAndUnionMergesBooknotes() throws Exception {
        String local = "{"
                + "\"updatedAt\":100,"
                + "\"location\":\"cfi-old\","
                + "\"booknotes\":["
                + "{\"id\":\"n1\",\"text\":\"local-edit\",\"updatedAt\":400},"
                + "{\"id\":\"n2\",\"text\":\"only-local\",\"updatedAt\":200}"
                + "]}";
        String remote = "{"
                + "\"updatedAt\":500,"
                + "\"location\":\"cfi-new\","
                + "\"booknotes\":["
                + "{\"id\":\"n1\",\"text\":\"remote-old\",\"updatedAt\":150},"
                + "{\"id\":\"n3\",\"text\":\"only-remote\",\"updatedAt\":350}"
                + "]}";

        GoogleDriveLibrarySync.MergeResult res = GoogleDriveLibrarySync.mergeConfigJson(local, remote);
        assertTrue(res.localChanged);
        assertTrue(res.remoteChanged);

        JSONObject merged = new JSONObject(res.mergedJson);
        assertEquals("cfi-new", merged.getString("location"));
        JSONArray notes = merged.getJSONArray("booknotes");
        assertEquals(3, notes.length());
        assertEquals("local-edit", findByField(notes, "id", "n1").getString("text"));
        assertEquals("only-local", findByField(notes, "id", "n2").getString("text"));
        assertEquals("only-remote", findByField(notes, "id", "n3").getString("text"));
    }

    @Test
    public void mergeConfigJsonReportsNoChangesWhenIdentical() throws Exception {
        String doc = "{\"updatedAt\":100,\"location\":\"p1\",\"booknotes\":[{\"id\":\"n1\",\"text\":\"hi\",\"updatedAt\":100}]}";
        GoogleDriveLibrarySync.MergeResult res = GoogleDriveLibrarySync.mergeConfigJson(doc, doc);
        assertFalse(res.localChanged);
        assertFalse(res.remoteChanged);
    }

    @Test
    public void pathAndQueryHelpersGuardAgainstTraversalAndQuotes() {
        assertEquals("O\\'Brien\\\\Books", GoogleDriveLibrarySync.escapeDriveQuery("O'Brien\\Books"));
        assertTrue(GoogleDriveLibrarySync.isSafeName("book_hash_123.epub"));
        assertFalse(GoogleDriveLibrarySync.isSafeName(""));
        assertFalse(GoogleDriveLibrarySync.isSafeName(".."));
        assertFalse(GoogleDriveLibrarySync.isSafeName("../secret"));
        assertFalse(GoogleDriveLibrarySync.isSafeName("a/b"));
        assertFalse(GoogleDriveLibrarySync.isSafeName("a\\b"));
    }

    private static JSONObject findByField(JSONArray arr, String field, String value) throws Exception {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            if (value.equals(obj.optString(field))) {
                return obj;
            }
        }
        throw new AssertionError("Missing " + field + "=" + value);
    }
}
