package com.craftora.order.config;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessagePreparator;

/**
 * Sends mail through Brevo's HTTPS API (https://api.brevo.com/v3/smtp/email) instead of SMTP.
 *
 * Railway's Hobby plan blocks outbound SMTP ports (25/465/587/2525), so the normal Spring SMTP sender
 * hangs there. This class implements the same {@link JavaMailSender} interface, so every existing caller
 * (MimeMessageHelper, setFrom/setTo/setBcc/setSubject/setText) keeps working unchanged; the finished
 * MimeMessage is converted to Brevo's JSON format and posted over HTTPS.
 *
 * Enabled only when the BREVO_API_KEY environment variable (property brevo.api-key) is set; see
 * BrevoMailConfig. Without it, Spring Boot's regular SMTP sender is used (local development).
 */
public class BrevoApiMailSender implements JavaMailSender {

    private static final Logger log = LoggerFactory.getLogger(BrevoApiMailSender.class);

    private final String apiKey;
    private final URI apiUri;
    private final HttpClient httpClient;
    private final Session session = Session.getInstance(new Properties());

    public BrevoApiMailSender(String apiKey, String apiUrl) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("BREVO_API_KEY is empty");
        }
        this.apiKey = apiKey.trim();
        this.apiUri = URI.create(apiUrl);
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    // ---------------------------------------------------------------- message creation

    @Override
    public MimeMessage createMimeMessage() {
        return new MimeMessage(session);
    }

    @Override
    public MimeMessage createMimeMessage(InputStream contentStream) throws MailException {
        try {
            return new MimeMessage(session, contentStream);
        } catch (MessagingException ex) {
            throw new MailParseException("Could not parse MIME message", ex);
        }
    }

    // ---------------------------------------------------------------- sending

    @Override
    public void send(MimeMessage mimeMessage) throws MailException {
        send(new MimeMessage[] {mimeMessage});
    }

    @Override
    public void send(MimeMessage... mimeMessages) throws MailException {
        for (MimeMessage message : mimeMessages) {
            String json;
            try {
                message.saveChanges(); // fills in Content-Type headers so the parts can be told apart
                json = toBrevoJson(message);
            } catch (MessagingException | IOException ex) {
                throw new MailPreparationException("Could not read the email message", ex);
            }
            post(json);
        }
    }

    @Override
    public void send(MimeMessagePreparator mimeMessagePreparator) throws MailException {
        send(new MimeMessagePreparator[] {mimeMessagePreparator});
    }

    @Override
    public void send(MimeMessagePreparator... mimeMessagePreparators) throws MailException {
        List<MimeMessage> messages = new ArrayList<>();
        for (MimeMessagePreparator preparator : mimeMessagePreparators) {
            MimeMessage message = createMimeMessage();
            try {
                preparator.prepare(message);
            } catch (MailException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new MailPreparationException(ex);
            }
            messages.add(message);
        }
        send(messages.toArray(new MimeMessage[0]));
    }

    @Override
    public void send(SimpleMailMessage simpleMessage) throws MailException {
        send(new SimpleMailMessage[] {simpleMessage});
    }

    @Override
    public void send(SimpleMailMessage... simpleMessages) throws MailException {
        for (SimpleMailMessage simple : simpleMessages) {
            StringBuilder json = new StringBuilder("{");
            json.append("\"sender\":").append(addressJson(simple.getFrom(), null));
            json.append(",\"to\":").append(addressListJson(simple.getTo()));
            if (simple.getCc() != null && simple.getCc().length > 0) {
                json.append(",\"cc\":").append(addressListJson(simple.getCc()));
            }
            if (simple.getBcc() != null && simple.getBcc().length > 0) {
                json.append(",\"bcc\":").append(addressListJson(simple.getBcc()));
            }
            if (simple.getReplyTo() != null) {
                json.append(",\"replyTo\":").append(addressJson(simple.getReplyTo(), null));
            }
            String text = simple.getText() == null ? "" : simple.getText();
            json.append(",\"subject\":").append(quote(simple.getSubject() == null ? "" : simple.getSubject()));
            json.append(",\"textContent\":").append(quote(text));
            json.append(",\"htmlContent\":").append(quote(textToHtml(text)));
            json.append('}');
            post(json.toString());
        }
    }

    // ---------------------------------------------------------------- HTTP

    private void post(String json) {
        HttpRequest request = HttpRequest.newBuilder(apiUri)
                .timeout(Duration.ofSeconds(20))
                .header("api-key", apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new MailSendException("Could not reach the Brevo email API", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new MailSendException("Interrupted while sending email through Brevo", ex);
        }
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String body = response.body() == null ? "" : response.body();
            if (body.length() > 500) {
                body = body.substring(0, 500);
            }
            throw new MailSendException("Brevo email API returned HTTP " + status + ": " + body);
        }
        log.debug("Email sent through Brevo API (HTTP {}).", status);
    }

    // ---------------------------------------------------------------- MimeMessage -> Brevo JSON

    private static final class Collected {
        String text;
        String html;
        final List<String> attachments = new ArrayList<>();
    }

    private String toBrevoJson(MimeMessage message) throws MessagingException, IOException {
        Address[] from = message.getFrom();
        if (from == null || from.length == 0) {
            throw new MessagingException("Email has no sender address");
        }
        Address[] to = message.getRecipients(Message.RecipientType.TO);
        if (to == null || to.length == 0) {
            throw new MessagingException("Email has no recipient");
        }

        Collected collected = new Collected();
        collect(message, collected);

        StringBuilder json = new StringBuilder("{");
        json.append("\"sender\":").append(addressJson(from[0]));
        json.append(",\"to\":").append(addressListJson(to));
        Address[] cc = message.getRecipients(Message.RecipientType.CC);
        if (cc != null && cc.length > 0) {
            json.append(",\"cc\":").append(addressListJson(cc));
        }
        Address[] bcc = message.getRecipients(Message.RecipientType.BCC);
        if (bcc != null && bcc.length > 0) {
            json.append(",\"bcc\":").append(addressListJson(bcc));
        }
        Address[] replyTo = message.getReplyTo();
        if (replyTo != null && replyTo.length > 0 && !sameAddress(replyTo[0], from[0])) {
            json.append(",\"replyTo\":").append(addressJson(replyTo[0]));
        }
        String subject = message.getSubject();
        json.append(",\"subject\":").append(quote(subject == null ? "" : subject));
        String html = collected.html != null ? collected.html
                : textToHtml(collected.text == null ? "" : collected.text);
        json.append(",\"htmlContent\":").append(quote(html));
        if (collected.text != null) {
            json.append(",\"textContent\":").append(quote(collected.text));
        }
        if (!collected.attachments.isEmpty()) {
            json.append(",\"attachment\":[").append(String.join(",", collected.attachments)).append(']');
        }
        json.append('}');
        return json.toString();
    }

    /** Walks the MIME tree and picks out the plain-text body, the HTML body and any attachments. */
    private void collect(Part part, Collected out) throws MessagingException, IOException {
        String disposition = part.getDisposition();
        boolean attachment = Part.ATTACHMENT.equalsIgnoreCase(disposition)
                || (part.getFileName() != null && !part.isMimeType("multipart/*"));
        if (attachment) {
            String name = part.getFileName() == null ? "attachment" : part.getFileName();
            byte[] bytes = readAll(part.getInputStream());
            out.attachments.add("{\"name\":" + quote(name) + ",\"content\":"
                    + quote(Base64.getEncoder().encodeToString(bytes)) + "}");
            return;
        }
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                collect(multipart.getBodyPart(i), out);
            }
            return;
        }
        if (part.isMimeType("text/html")) {
            if (out.html == null) {
                out.html = String.valueOf(part.getContent());
            }
            return;
        }
        if (part.isMimeType("text/plain")) {
            if (out.text == null) {
                out.text = String.valueOf(part.getContent());
            }
        }
        // Other inline parts (e.g. images) are not used by this application and are ignored.
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            input.transferTo(buffer);
            return buffer.toByteArray();
        }
    }

    // ---------------------------------------------------------------- JSON helpers

    private static boolean sameAddress(Address a, Address b) {
        if (a instanceof InternetAddress ia && b instanceof InternetAddress ib) {
            return ia.getAddress() != null && ia.getAddress().equalsIgnoreCase(ib.getAddress());
        }
        return a.toString().equalsIgnoreCase(b.toString());
    }

    private static String addressListJson(Address[] addresses) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < addresses.length; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(addressJson(addresses[i]));
        }
        return json.append(']').toString();
    }

    private static String addressListJson(String[] addresses) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < addresses.length; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(addressJson(addresses[i], null));
        }
        return json.append(']').toString();
    }

    private static String addressJson(Address address) {
        if (address instanceof InternetAddress internet) {
            return addressJson(internet.getAddress(), internet.getPersonal());
        }
        return addressJson(address.toString(), null);
    }

    /** Accepts "a@b.com" or "Name <a@b.com>" as well as an explicit name. */
    private static String addressJson(String email, String name) {
        String value = email == null ? "" : email.trim();
        if (name == null && value.contains("<") && value.endsWith(">")) {
            try {
                InternetAddress parsed = new InternetAddress(value);
                value = parsed.getAddress();
                name = parsed.getPersonal();
            } catch (MessagingException ignored) {
                // keep the raw value; Brevo will reject it with a clear error
            }
        }
        StringBuilder json = new StringBuilder("{\"email\":").append(quote(value));
        if (name != null && !name.isBlank()) {
            json.append(",\"name\":").append(quote(name));
        }
        return json.append('}').toString();
    }

    private static String textToHtml(String text) {
        String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<div style=\"white-space:pre-wrap;font-family:Arial,sans-serif\">" + escaped + "</div>";
    }

    static String quote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
