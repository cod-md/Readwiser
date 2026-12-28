package com.codmd.readwiser;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class EmailFormatter {

    private EmailFormatter() {}

    public static final class FormattedEmail {
        public final String subject;
        public final String plainText;
        public final String html;

        public FormattedEmail(String subject, String plainText, String html) {
            this.subject = subject;
            this.plainText = plainText;
            this.html = html;
        }
    }

    public static FormattedEmail formatDigest(
            ReadwiserConfig config,
            List<HighlightModels.HighlightItem> items
    ) {
        Map<String, List<HighlightModels.HighlightItem>> byBook = new LinkedHashMap<>();
        Map<String, String> bookAuthors = new LinkedHashMap<>();
        for (HighlightModels.HighlightItem item : items) {
            byBook.computeIfAbsent(item.bookTitle, k -> new ArrayList<>()).add(item);
            if (!bookAuthors.containsKey(item.bookTitle) && !item.bookAuthor.isEmpty()) {
                bookAuthors.put(item.bookTitle, item.bookAuthor);
            }
        }

        String bookList = String.join(", ", byBook.keySet());
        if (bookList.length() > 80) {
            bookList = byBook.size() + " books";
        }
        String dateStr = new SimpleDateFormat("MMM d, yyyy", Locale.US).format(new Date());

        String template = (config.subjectTemplate == null || config.subjectTemplate.trim().isEmpty())
                ? "Readwiser — {count} highlight(s) from {books}"
                : config.subjectTemplate;
        String subject = sanitizeHeader(template
                .replace("{count}", String.valueOf(items.size()))
                .replace("{books}", bookList.isEmpty() ? "Readest" : bookList)
                .replace("{date}", dateStr));

        // Plain text
        StringBuilder txt = new StringBuilder();
        txt.append("Readwiser Digest (").append(dateStr).append(")\n");
        txt.append(items.size()).append(" highlight(s) from ").append(byBook.size()).append(" book(s)\n\n");
        for (Map.Entry<String, List<HighlightModels.HighlightItem>> entry : byBook.entrySet()) {
            String title = entry.getKey();
            String author = bookAuthors.getOrDefault(title, "");
            txt.append("=== ").append(title);
            if (!author.isEmpty()) {
                txt.append(" — ").append(author);
            }
            txt.append(" ===\n\n");
            for (HighlightModels.HighlightItem h : entry.getValue()) {
                txt.append("> ").append(h.getDisplayText()).append("\n");
                if (h.hasNote()) {
                    txt.append("  Note: ").append(h.note).append("\n");
                }
                List<String> meta = new ArrayList<>();
                if (h.page >= 0) meta.add("Page " + h.page);
                if (!h.color.isEmpty()) meta.add(h.color);
                if (!h.type.isEmpty()) meta.add(h.type);
                if (!meta.isEmpty()) {
                    txt.append("  [").append(String.join(" · ", meta)).append("]\n");
                }
                txt.append("\n");
            }
        }
        txt.append("— Sent automatically by Readwiser (Readest Vector/LSPosed module)\n");

        // HTML
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><body style=\"margin:0;padding:24px;background:#f4f5f7;")
                .append("font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;")
                .append("color:#1f2937;\">");
        html.append("<div style=\"max-width:640px;margin:0 auto;background:#ffffff;border-radius:12px;")
                .append("padding:28px;border:1px solid #e5e7eb;\">");
        html.append("<div style=\"border-bottom:1px solid #e5e7eb;padding-bottom:14px;margin-bottom:20px;\">")
                .append("<div style=\"font-size:20px;font-weight:700;color:#111827;\">Readwiser Digest</div>")
                .append("<div style=\"font-size:13px;color:#6b7280;margin-top:4px;\">")
                .append(items.size()).append(" highlight").append(items.size() == 1 ? "" : "s")
                .append(" · ").append(byBook.size()).append(" book").append(byBook.size() == 1 ? "" : "s")
                .append(" · ").append(escapeHtml(dateStr))
                .append("</div></div>");

        for (Map.Entry<String, List<HighlightModels.HighlightItem>> entry : byBook.entrySet()) {
            String title = entry.getKey();
            String author = bookAuthors.getOrDefault(title, "");
            html.append("<h2 style=\"font-size:16px;font-weight:600;color:#111827;margin:20px 0 4px;\">")
                    .append(escapeHtml(title)).append("</h2>");
            if (!author.isEmpty()) {
                html.append("<div style=\"font-size:13px;color:#6b7280;margin-bottom:10px;\">")
                        .append(escapeHtml(author)).append("</div>");
            }

            for (HighlightModels.HighlightItem h : entry.getValue()) {
                String accent = colorHex(h.color);
                html.append("<div style=\"border-left:4px solid ").append(accent)
                        .append(";background:#f9fafb;padding:12px 16px;border-radius:0 8px 8px 0;margin:10px 0;\">");
                html.append("<div style=\"font-size:15px;line-height:1.55;color:#111827;white-space:pre-wrap;\">")
                        .append(escapeHtml(h.getDisplayText())).append("</div>");
                if (h.hasNote()) {
                    html.append("<div style=\"margin-top:8px;padding-top:8px;border-top:1px dashed #d1d5db;")
                            .append("font-size:13px;color:#374151;white-space:pre-wrap;\"><strong>Note:</strong> ")
                            .append(escapeHtml(h.note)).append("</div>");
                }
                List<String> meta = new ArrayList<>();
                if (h.page >= 0) meta.add("Page " + h.page);
                if (!h.type.isEmpty()) meta.add(h.type);
                if (!h.color.isEmpty()) meta.add(h.color);
                if (!meta.isEmpty()) {
                    html.append("<div style=\"margin-top:6px;font-size:11px;color:#6b7280;\">")
                            .append(escapeHtml(String.join(" · ", meta))).append("</div>");
                }
                html.append("</div>");
            }
        }

        html.append("<div style=\"margin-top:24px;padding-top:12px;border-top:1px solid #e5e7eb;")
                .append("font-size:11px;color:#9ca3af;text-align:center;\">")
                .append("Sent automatically by Readwiser for Readest</div>");
        html.append("</div></body></html>");

        return new FormattedEmail(subject, txt.toString(), html.toString());
    }

    public static FormattedEmail formatTestEmail(int bookCount, int highlightCount) {
        String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        String subject = "Readwiser Test Email — Connection Successful";
        String plain = "Your Readwiser SMTP settings are working!\n\n"
                + "Synced library: " + bookCount + " book(s), " + highlightCount + " highlight(s).\n"
                + "Sent at: " + dateStr + "\n";
        String html = "<!DOCTYPE html><html><body style=\"font-family:sans-serif;padding:24px;color:#111827;\">"
                + "<h2 style=\"margin:0 0 8px;\">Readwiser Test Email</h2>"
                + "<p>Your SMTP configuration is working properly.</p>"
                + "<p style=\"color:#4b5563;font-size:14px;\">Synced library: <strong>" + bookCount
                + "</strong> book(s), <strong>" + highlightCount + "</strong> highlight(s).<br/>"
                + "Sent at: " + escapeHtml(dateStr) + "</p>"
                + "</body></html>";
        return new FormattedEmail(subject, plain, html);
    }

    public static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    public static String sanitizeHeader(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String colorHex(String color) {
        if (color == null) return "#f59e0b";
        String c = color.trim().toLowerCase(Locale.ROOT);
        if (c.startsWith("#") && (c.length() == 4 || c.length() == 7)) {
            return c;
        }
        switch (c) {
            case "red":
                return "#ef4444";
            case "green":
                return "#22c55e";
            case "blue":
                return "#3b82f6";
            case "violet":
                return "#8b5cf6";
            case "yellow":
            default:
                return "#eab308";
        }
    }
}
