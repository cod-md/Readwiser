package com.codmd.readwiser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class ReadwiserConfig {

    public static final String MODE_RANDOM = "RANDOM";
    public static final String MODE_SELECTED_ONLY = "SELECTED_ONLY";
    public static final String MODE_NEW_ONLY = "NEW_ONLY";
    public static final String MODE_ALL_MATCHING = "ALL_MATCHING";

    public static final String SEC_SSL = "SSL";
    public static final String SEC_STARTTLS = "STARTTLS";
    public static final String SEC_NONE = "NONE";

    public boolean enabled = false;
    public String recipientEmail = "";
    public String senderEmail = "";
    public String senderName = "Readwiser";
    public String subjectTemplate = "Readwiser — {count} highlight(s) from {books}";

    public String smtpHost = "smtp.gmail.com";
    public int smtpPort = 465;
    public String smtpSecurity = SEC_SSL;
    public String smtpUsername = "";
    public String smtpPassword = "";

    public List<String> scheduleTimes = new ArrayList<>(Collections.singletonList("08:00"));
    public Set<Integer> daysOfWeek = new LinkedHashSet<>(Arrays.asList(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
    ));

    public String digestMode = MODE_RANDOM;
    public int maxPerEmail = 5;
    public boolean avoidRepeats = true;
    public boolean withNotesOnly = false;
    public Set<String> allowedTypes = new LinkedHashSet<>(Arrays.asList("annotation", "excerpt"));
    public Set<String> allowedColors = new LinkedHashSet<>(); // empty = all colors
    public Set<String> selectedBookHashes = new LinkedHashSet<>(); // empty = all books
    public Set<String> selectedHighlightIds = new LinkedHashSet<>(); // "bookHash::noteId"

    public boolean showInAppButton = true;
    public String syncToken = "";

    public void ensureSyncToken() {
        if (syncToken == null || syncToken.trim().isEmpty()) {
            syncToken = UUID.randomUUID().toString();
        }
    }

    public boolean isEmailConfigured() {
        return !isBlank(recipientEmail)
                && !isBlank(smtpHost)
                && smtpPort > 0
                && !isBlank(getEffectiveFromEmail());
    }

    public String getEffectiveFromEmail() {
        if (!isBlank(senderEmail)) {
            return senderEmail.trim();
        }
        if (!isBlank(smtpUsername) && smtpUsername.contains("@")) {
            return smtpUsername.trim();
        }
        return recipientEmail != null ? recipientEmail.trim() : "";
    }

    public String toJsonString() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("enabled", enabled);
            obj.put("recipientEmail", nonNull(recipientEmail));
            obj.put("senderEmail", nonNull(senderEmail));
            obj.put("senderName", isBlank(senderName) ? "Readwiser" : senderName.trim());
            obj.put("subjectTemplate", isBlank(subjectTemplate)
                    ? "Readwiser — {count} highlight(s) from {books}" : subjectTemplate);

            obj.put("smtpHost", nonNull(smtpHost));
            obj.put("smtpPort", smtpPort);
            obj.put("smtpSecurity", nonNull(smtpSecurity).isEmpty() ? SEC_SSL : smtpSecurity);
            obj.put("smtpUsername", nonNull(smtpUsername));
            obj.put("smtpPassword", nonNull(smtpPassword));

            obj.put("scheduleTimes", new JSONArray(scheduleTimes));
            obj.put("daysOfWeek", new JSONArray(daysOfWeek));

            obj.put("digestMode", isBlank(digestMode) ? MODE_RANDOM : digestMode);
            obj.put("maxPerEmail", Math.max(1, maxPerEmail));
            obj.put("avoidRepeats", avoidRepeats);
            obj.put("withNotesOnly", withNotesOnly);
            obj.put("allowedTypes", new JSONArray(allowedTypes));
            obj.put("allowedColors", new JSONArray(allowedColors));
            obj.put("selectedBookHashes", new JSONArray(selectedBookHashes));
            obj.put("selectedHighlightIds", new JSONArray(selectedHighlightIds));

            obj.put("showInAppButton", showInAppButton);
            obj.put("syncToken", nonNull(syncToken));
            return obj.toString();
        } catch (JSONException e) {
            throw new IllegalStateException("Failed to serialize ReadwiserConfig", e);
        }
    }

    public static ReadwiserConfig fromJsonString(String json) {
        ReadwiserConfig cfg = new ReadwiserConfig();
        if (json == null || json.trim().isEmpty()) {
            return cfg;
        }
        try {
            JSONObject obj = new JSONObject(json);
            cfg.enabled = obj.optBoolean("enabled", false);
            cfg.recipientEmail = obj.optString("recipientEmail", "");
            cfg.senderEmail = obj.optString("senderEmail", "");
            cfg.senderName = obj.optString("senderName", "Readwiser");
            cfg.subjectTemplate = obj.optString(
                    "subjectTemplate", "Readwiser — {count} highlight(s) from {books}");

            cfg.smtpHost = obj.optString("smtpHost", "smtp.gmail.com");
            cfg.smtpPort = obj.optInt("smtpPort", 465);
            cfg.smtpSecurity = obj.optString("smtpSecurity", SEC_SSL);
            cfg.smtpUsername = obj.optString("smtpUsername", "");
            cfg.smtpPassword = obj.optString("smtpPassword", "");

            if (obj.has("scheduleTimes")) {
                cfg.scheduleTimes = readStringList(obj.optJSONArray("scheduleTimes"));
            }
            if (obj.has("daysOfWeek")) {
                cfg.daysOfWeek = readIntSet(obj.optJSONArray("daysOfWeek"));
            }

            cfg.digestMode = obj.optString("digestMode", MODE_RANDOM);
            cfg.maxPerEmail = Math.max(1, obj.optInt("maxPerEmail", 5));
            cfg.avoidRepeats = obj.optBoolean("avoidRepeats", true);
            cfg.withNotesOnly = obj.optBoolean("withNotesOnly", false);
            if (obj.has("allowedTypes")) {
                cfg.allowedTypes = new LinkedHashSet<>(readStringList(obj.optJSONArray("allowedTypes")));
            }
            if (obj.has("allowedColors")) {
                cfg.allowedColors = new LinkedHashSet<>(readStringList(obj.optJSONArray("allowedColors")));
            }
            if (obj.has("selectedBookHashes")) {
                cfg.selectedBookHashes = new LinkedHashSet<>(
                        readStringList(obj.optJSONArray("selectedBookHashes")));
            }
            if (obj.has("selectedHighlightIds")) {
                cfg.selectedHighlightIds = new LinkedHashSet<>(
                        readStringList(obj.optJSONArray("selectedHighlightIds")));
            }

            cfg.showInAppButton = obj.optBoolean("showInAppButton", true);
            cfg.syncToken = obj.optString("syncToken", "");
        } catch (JSONException ignored) {
            // Return defaults if config is corrupted
        }
        return cfg;
    }

    private static List<String> readStringList(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, null);
            if (v != null && !v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static Set<Integer> readIntSet(JSONArray arr) {
        Set<Integer> out = new LinkedHashSet<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            out.add(arr.optInt(i));
        }
        return out;
    }

    public static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
