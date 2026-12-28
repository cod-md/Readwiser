package com.codmd.readwiser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class HighlightModels {

    private HighlightModels() {}

    public static String compositeId(String bookHash, String noteId) {
        return (bookHash == null ? "" : bookHash) + "::" + (noteId == null ? "" : noteId);
    }

    public static final class HighlightItem {
        public final String bookHash;
        public final String bookTitle;
        public final String bookAuthor;
        public final String id;
        public final String type;
        public final String text;
        public final String note;
        public final String color;
        public final String style;
        public final int page; // -1 if unknown
        public final String cfi;
        public final long createdAt;
        public final long updatedAt;

        public HighlightItem(
                String bookHash,
                String bookTitle,
                String bookAuthor,
                String id,
                String type,
                String text,
                String note,
                String color,
                String style,
                int page,
                String cfi,
                long createdAt,
                long updatedAt
        ) {
            this.bookHash = bookHash == null ? "" : bookHash;
            this.bookTitle = bookTitle == null ? "" : bookTitle;
            this.bookAuthor = bookAuthor == null ? "" : bookAuthor;
            this.id = id == null ? "" : id;
            this.type = type == null ? "annotation" : type;
            this.text = text == null ? "" : text;
            this.note = note == null ? "" : note;
            this.color = color == null ? "" : color;
            this.style = style == null ? "" : style;
            this.page = page;
            this.cfi = cfi == null ? "" : cfi;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
        }

        public String getCompositeId() {
            return compositeId(bookHash, id);
        }

        public boolean hasNote() {
            return note != null && !note.trim().isEmpty();
        }

        public String getDisplayText() {
            if (!text.trim().isEmpty()) {
                return text;
            }
            if ("bookmark".equals(type)) {
                return page >= 0 ? "Bookmark — Page " + page : "Bookmark";
            }
            return note;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("type", type);
            o.put("text", text);
            o.put("note", note);
            o.put("color", color);
            o.put("style", style);
            o.put("page", page);
            o.put("cfi", cfi);
            o.put("createdAt", createdAt);
            o.put("updatedAt", updatedAt);
            return o;
        }

        public static HighlightItem fromJson(JSONObject o, String bookHash, String title, String author) {
            return new HighlightItem(
                    bookHash,
                    title,
                    author,
                    o.optString("id", ""),
                    o.optString("type", "annotation"),
                    o.optString("text", ""),
                    o.optString("note", ""),
                    o.optString("color", ""),
                    o.optString("style", ""),
                    o.optInt("page", -1),
                    o.optString("cfi", ""),
                    o.optLong("createdAt", 0L),
                    o.optLong("updatedAt", 0L)
            );
        }
    }

    public static final class BookInfo {
        public final String hash;
        public final String title;
        public final String author;
        public final List<HighlightItem> highlights = new ArrayList<>();

        public BookInfo(String hash, String title, String author) {
            this.hash = hash == null ? "" : hash;
            this.title = title == null || title.trim().isEmpty() ? "Untitled Book" : title;
            this.author = author == null ? "" : author;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("hash", hash);
            o.put("title", title);
            o.put("author", author);
            JSONArray arr = new JSONArray();
            for (HighlightItem h : highlights) {
                arr.put(h.toJson());
            }
            o.put("highlights", arr);
            return o;
        }

        public static BookInfo fromJson(JSONObject o) {
            BookInfo b = new BookInfo(
                    o.optString("hash", ""),
                    o.optString("title", "Untitled Book"),
                    o.optString("author", "")
            );
            JSONArray arr = o.optJSONArray("highlights");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject ho = arr.optJSONObject(i);
                    if (ho != null) {
                        b.highlights.add(HighlightItem.fromJson(ho, b.hash, b.title, b.author));
                    }
                }
            }
            return b;
        }
    }

    public static final class LibrarySnapshot {
        public final long syncedAt;
        public final String sourceDir;
        public final List<BookInfo> books = new ArrayList<>();

        public LibrarySnapshot(long syncedAt, String sourceDir) {
            this.syncedAt = syncedAt;
            this.sourceDir = sourceDir == null ? "" : sourceDir;
        }

        public int totalHighlights() {
            int sum = 0;
            for (BookInfo b : books) {
                sum += b.highlights.size();
            }
            return sum;
        }

        public List<HighlightItem> allHighlights() {
            List<HighlightItem> out = new ArrayList<>();
            for (BookInfo b : books) {
                out.addAll(b.highlights);
            }
            return out;
        }

        public String toJsonString() {
            try {
                JSONObject o = new JSONObject();
                o.put("version", 1);
                o.put("syncedAt", syncedAt);
                o.put("sourceDir", sourceDir);
                JSONArray arr = new JSONArray();
                for (BookInfo b : books) {
                    arr.put(b.toJson());
                }
                o.put("books", arr);
                return o.toString();
            } catch (JSONException e) {
                throw new IllegalStateException("Failed to serialize LibrarySnapshot", e);
            }
        }

        public static LibrarySnapshot fromJsonString(String json) {
            if (json == null || json.trim().isEmpty()) {
                return new LibrarySnapshot(0L, "");
            }
            try {
                JSONObject o = new JSONObject(json);
                LibrarySnapshot snap = new LibrarySnapshot(
                        o.optLong("syncedAt", 0L),
                        o.optString("sourceDir", "")
                );
                JSONArray arr = o.optJSONArray("books");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject bo = arr.optJSONObject(i);
                        if (bo != null) {
                            snap.books.add(BookInfo.fromJson(bo));
                        }
                    }
                }
                return snap;
            } catch (JSONException e) {
                return new LibrarySnapshot(0L, "");
            }
        }
    }
}
