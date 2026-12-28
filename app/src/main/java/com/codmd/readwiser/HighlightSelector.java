package com.codmd.readwiser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Filters and selects highlights to email according to ReadwiserConfig
 * and tracks sent IDs to avoid repeats across scheduled digests.
 */
public final class HighlightSelector {

    private HighlightSelector() {}

    public static final class DigestState {
        public final Set<String> sentIds = new HashSet<>();
        public long lastSentAt = 0L;
        public String lastSentSlotKey = "";

        public String toJsonString() {
            try {
                JSONObject o = new JSONObject();
                o.put("lastSentAt", lastSentAt);
                o.put("lastSentSlotKey", lastSentSlotKey == null ? "" : lastSentSlotKey);
                o.put("sentIds", new JSONArray(sentIds));
                return o.toString();
            } catch (JSONException e) {
                throw new IllegalStateException("Failed to serialize DigestState", e);
            }
        }

        public static DigestState fromJsonString(String json) {
            DigestState s = new DigestState();
            if (json == null || json.trim().isEmpty()) {
                return s;
            }
            try {
                JSONObject o = new JSONObject(json);
                s.lastSentAt = o.optLong("lastSentAt", 0L);
                s.lastSentSlotKey = o.optString("lastSentSlotKey", "");
                JSONArray arr = o.optJSONArray("sentIds");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String v = arr.optString(i, null);
                        if (v != null && !v.isEmpty()) {
                            s.sentIds.add(v);
                        }
                    }
                }
            } catch (JSONException ignored) {
            }
            return s;
        }
    }

    public static List<HighlightModels.HighlightItem> filterCandidates(
            HighlightModels.LibrarySnapshot snapshot,
            ReadwiserConfig config
    ) {
        List<HighlightModels.HighlightItem> matches = new ArrayList<>();
        if (snapshot == null || config == null) {
            return matches;
        }

        boolean selectedOnly = ReadwiserConfig.MODE_SELECTED_ONLY.equals(config.digestMode);
        Set<String> normalizedColors = new HashSet<>();
        for (String c : config.allowedColors) {
            if (c != null && !c.trim().isEmpty()) {
                normalizedColors.add(c.trim().toLowerCase(Locale.ROOT));
            }
        }

        for (HighlightModels.BookInfo book : snapshot.books) {
            if (!config.selectedBookHashes.isEmpty() && !config.selectedBookHashes.contains(book.hash)) {
                continue;
            }
            for (HighlightModels.HighlightItem item : book.highlights) {
                if (selectedOnly) {
                    if (config.selectedHighlightIds.contains(item.getCompositeId())) {
                        matches.add(item);
                    }
                    continue;
                }
                if (!config.allowedTypes.isEmpty() && !config.allowedTypes.contains(item.type)) {
                    continue;
                }
                if (config.withNotesOnly && !item.hasNote()) {
                    continue;
                }
                if (!normalizedColors.isEmpty()) {
                    String color = item.color.trim().toLowerCase(Locale.ROOT);
                    if (!normalizedColors.contains(color)) {
                        continue;
                    }
                }
                // If user picked specific highlights in non-SELECTED_ONLY mode, honor them only in SELECTED_ONLY
                matches.add(item);
            }
        }
        return matches;
    }

    public static List<HighlightModels.HighlightItem> selectForDigest(
            HighlightModels.LibrarySnapshot snapshot,
            ReadwiserConfig config,
            DigestState state,
            Random random
    ) {
        List<HighlightModels.HighlightItem> candidates = filterCandidates(snapshot, config);
        if (candidates.isEmpty()) {
            return candidates;
        }

        int limit = Math.max(1, config.maxPerEmail);
        String mode = config.digestMode == null ? ReadwiserConfig.MODE_RANDOM : config.digestMode;

        if (ReadwiserConfig.MODE_NEW_ONLY.equals(mode)) {
            long since = state != null ? state.lastSentAt : 0L;
            List<HighlightModels.HighlightItem> newer = new ArrayList<>();
            for (HighlightModels.HighlightItem item : candidates) {
                long ts = Math.max(item.createdAt, item.updatedAt);
                if (ts > since) {
                    newer.add(item);
                }
            }
            newer.sort(Comparator.comparingLong(i -> Math.max(i.createdAt, i.updatedAt)));
            return subList(newer, limit);
        }

        if (ReadwiserConfig.MODE_ALL_MATCHING.equals(mode)) {
            return new ArrayList<>(candidates);
        }

        // RANDOM or SELECTED_ONLY
        List<HighlightModels.HighlightItem> pool = new ArrayList<>(candidates);
        if (config.avoidRepeats && state != null && !state.sentIds.isEmpty()) {
            List<HighlightModels.HighlightItem> unsent = new ArrayList<>();
            for (HighlightModels.HighlightItem item : pool) {
                if (!state.sentIds.contains(item.getCompositeId())) {
                    unsent.add(item);
                }
            }
            if (!unsent.isEmpty()) {
                pool = unsent;
            } else {
                // Full cycle completed: reset sent IDs for matching candidates and restart cleanly
                for (HighlightModels.HighlightItem item : candidates) {
                    state.sentIds.remove(item.getCompositeId());
                }
            }
        }

        if (ReadwiserConfig.MODE_RANDOM.equals(mode)) {
            Collections.shuffle(pool, random != null ? random : new Random());
        } else {
            // Preserve stable order by book then page/createdAt
            pool.sort(Comparator
                    .comparing((HighlightModels.HighlightItem i) -> i.bookTitle.toLowerCase(Locale.ROOT))
                    .thenComparingInt(i -> i.page < 0 ? Integer.MAX_VALUE : i.page)
                    .thenComparingLong(i -> i.createdAt));
        }
        return subList(pool, limit);
    }

    public static void markSent(
            DigestState state,
            List<HighlightModels.HighlightItem> sentItems,
            String slotKey,
            long nowMs
    ) {
        if (state == null) return;
        state.lastSentAt = nowMs;
        if (slotKey != null && !slotKey.isEmpty()) {
            state.lastSentSlotKey = slotKey;
        }
        if (sentItems != null) {
            for (HighlightModels.HighlightItem item : sentItems) {
                state.sentIds.add(item.getCompositeId());
            }
        }
    }

    private static List<HighlightModels.HighlightItem> subList(
            List<HighlightModels.HighlightItem> list, int limit
    ) {
        if (list.size() <= limit) {
            return list;
        }
        return new ArrayList<>(list.subList(0, limit));
    }
}
