package com.codmd.readwiser;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Lightweight, zero-dependency SMTP client supporting SSL (port 465),
 * STARTTLS (port 587), AUTH PLAIN / AUTH LOGIN, and UTF-8 HTML+text MIME.
 */
public final class SmtpClient {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private SmtpClient() {}

    public static void send(ReadwiserConfig config, EmailFormatter.FormattedEmail email) throws IOException {
        String host = config.smtpHost.trim();
        int port = config.smtpPort;
        String security = config.smtpSecurity == null ? ReadwiserConfig.SEC_SSL : config.smtpSecurity;
        String fromEmail = EmailFormatter.sanitizeHeader(config.getEffectiveFromEmail());
        String toEmail = EmailFormatter.sanitizeHeader(config.recipientEmail);
        String fromName = EmailFormatter.sanitizeHeader(config.senderName);

        if (host.isEmpty()) throw new IOException("SMTP host is empty");
        if (port <= 0 || port > 65535) throw new IOException("Invalid SMTP port: " + port);
        if (fromEmail.isEmpty()) throw new IOException("Sender email is empty");
        if (toEmail.isEmpty()) throw new IOException("Recipient email is empty");

        Socket rawSocket = new Socket();
        rawSocket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        rawSocket.setSoTimeout(READ_TIMEOUT_MS);

        Socket activeSocket = rawSocket;
        try {
            if (ReadwiserConfig.SEC_SSL.equalsIgnoreCase(security)) {
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) factory.createSocket(rawSocket, host, port, true);
                ssl.setSoTimeout(READ_TIMEOUT_MS);
                ssl.startHandshake();
                activeSocket = ssl;
            }

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.US_ASCII));
            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8));

            expectCode(readResponse(reader), 220, "Greeting");

            String ehloHost = "readwiser.local";
            String ehloResp = sendCommand(writer, reader, "EHLO " + ehloHost);
            expectCode(ehloResp, 250, "EHLO");

            if (ReadwiserConfig.SEC_STARTTLS.equalsIgnoreCase(security)) {
                expectCode(sendCommand(writer, reader, "STARTTLS"), 220, "STARTTLS");
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) factory.createSocket(activeSocket, host, port, true);
                ssl.setSoTimeout(READ_TIMEOUT_MS);
                ssl.startHandshake();
                activeSocket = ssl;
                reader = new BufferedReader(
                        new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.US_ASCII));
                writer = new BufferedWriter(
                        new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8));
                ehloResp = sendCommand(writer, reader, "EHLO " + ehloHost);
                expectCode(ehloResp, 250, "EHLO after STARTTLS");
            }

            // Authenticate when credentials are provided
            if (!ReadwiserConfig.isBlank(config.smtpUsername)
                    || !ReadwiserConfig.isBlank(config.smtpPassword)) {
                String user = config.smtpUsername == null ? "" : config.smtpUsername;
                String pass = config.smtpPassword == null ? "" : config.smtpPassword;
                String upperEhlo = ehloResp.toUpperCase(Locale.ROOT);
                if (upperEhlo.contains("PLAIN")) {
                    String token = "\0" + user + "\0" + pass;
                    String encoded = Base64.getEncoder()
                            .encodeToString(token.getBytes(StandardCharsets.UTF_8));
                    expectCode(sendCommand(writer, reader, "AUTH PLAIN " + encoded), 235, "AUTH PLAIN");
                } else {
                    expectCode(sendCommand(writer, reader, "AUTH LOGIN"), 334, "AUTH LOGIN");
                    expectCode(sendCommand(writer, reader,
                            Base64.getEncoder().encodeToString(user.getBytes(StandardCharsets.UTF_8))),
                            334, "AUTH username");
                    expectCode(sendCommand(writer, reader,
                            Base64.getEncoder().encodeToString(pass.getBytes(StandardCharsets.UTF_8))),
                            235, "AUTH password");
                }
            }

            expectCode(sendCommand(writer, reader, "MAIL FROM:<" + fromEmail + ">"), 250, "MAIL FROM");

            // Support comma-separated recipients
            String[] recipients = toEmail.split(",");
            int accepted = 0;
            for (String rcpt : recipients) {
                String addr = rcpt.trim();
                if (addr.isEmpty()) continue;
                String rcptResp = sendCommand(writer, reader, "RCPT TO:<" + addr + ">");
                int code = parseCode(rcptResp);
                if (code != 250 && code != 251) {
                    throw new IOException("RCPT TO rejected (" + rcptResp + ")");
                }
                accepted++;
            }
            if (accepted == 0) {
                throw new IOException("No valid recipient addresses");
            }

            expectCode(sendCommand(writer, reader, "DATA"), 354, "DATA");

            String message = buildMimeMessage(fromName, fromEmail, toEmail, email);
            writer.write(dotStuff(message));
            writer.write("\r\n.\r\n");
            writer.flush();

            expectCode(readResponse(reader), 250, "Message body");

            try {
                sendCommand(writer, reader, "QUIT");
            } catch (IOException ignored) {
            }
        } finally {
            try {
                activeSocket.close();
            } catch (IOException ignored) {
            }
        }
    }

    static String buildMimeMessage(
            String fromName,
            String fromEmail,
            String toEmail,
            EmailFormatter.FormattedEmail email
    ) {
        String boundary = "readwiser_" + UUID.randomUUID().toString().replace("-", "");
        String rfcDate = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(new Date());
        String encodedSubject = encodeMimeWord(email.subject);
        String fromHeader = (fromName == null || fromName.isEmpty())
                ? "<" + fromEmail + ">"
                : encodeMimeWord(fromName) + " <" + fromEmail + ">";

        StringBuilder sb = new StringBuilder();
        sb.append("From: ").append(fromHeader).append("\r\n");
        sb.append("To: ").append(toEmail).append("\r\n");
        sb.append("Subject: ").append(encodedSubject).append("\r\n");
        sb.append("Date: ").append(rfcDate).append("\r\n");
        sb.append("Message-ID: <").append(UUID.randomUUID()).append("@readwiser.local>\r\n");
        sb.append("MIME-Version: 1.0\r\n");
        sb.append("Content-Type: multipart/alternative; boundary=\"").append(boundary).append("\"\r\n");
        sb.append("\r\n");

        // Plain-text part
        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Type: text/plain; charset=UTF-8\r\n");
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n");
        sb.append(wrapBase64(email.plainText)).append("\r\n");

        // HTML part
        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Type: text/html; charset=UTF-8\r\n");
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n");
        sb.append(wrapBase64(email.html)).append("\r\n");

        sb.append("--").append(boundary).append("--\r\n");
        return sb.toString();
    }

    private static String encodeMimeWord(String text) {
        if (text == null || text.isEmpty()) return "";
        boolean ascii = true;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 127) {
                ascii = false;
                break;
            }
        }
        if (ascii) return text;
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        return "=?UTF-8?B?" + b64 + "?=";
    }

    private static String wrapBase64(String content) {
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        return Base64.getMimeEncoder(76, new byte[]{'\r', '\n'}).encodeToString(bytes);
    }

    private static String dotStuff(String body) {
        String normalized = body.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n", -1);
        StringBuilder out = new StringBuilder(body.length() + 16);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith(".")) {
                out.append('.');
            }
            out.append(line);
            if (i < lines.length - 1) {
                out.append("\r\n");
            }
        }
        return out.toString();
    }

    private static String sendCommand(BufferedWriter writer, BufferedReader reader, String cmd)
            throws IOException {
        writer.write(cmd);
        writer.write("\r\n");
        writer.flush();
        return readResponse(reader);
    }

    private static String readResponse(BufferedReader reader) throws IOException {
        StringBuilder full = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (full.length() > 0) full.append('\n');
            full.append(line);
            if (line.length() >= 3 && (line.length() == 3 || line.charAt(3) == ' ')) {
                break;
            }
        }
        if (full.length() == 0) {
            throw new IOException("SMTP connection closed unexpectedly");
        }
        return full.toString();
    }

    private static int parseCode(String response) {
        if (response == null || response.length() < 3) return -1;
        try {
            return Integer.parseInt(response.substring(0, 3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void expectCode(String response, int expected, String stage) throws IOException {
        int code = parseCode(response);
        if (code != expected) {
            throw new IOException("SMTP " + stage + " failed (expected " + expected + ", got: " + response + ")");
        }
    }
}
