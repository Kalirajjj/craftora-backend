package com.craftora.order.service;

import com.craftora.order.model.Order;
import com.craftora.order.model.OrderItem;
import com.craftora.order.model.OrderItemCustomization;
import com.craftora.order.model.OrderPaymentStatus;
import com.craftora.order.repository.OrderRepository;
import jakarta.mail.internet.MimeMessage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/**
 * "New order received" email for the admin team.
 *
 * Checkout never calls this directly: it only queues a NEW_ORDER_ADMIN_EMAIL row in order_outbox,
 * and {@link OrderOutboxWorker} calls {@link #sendNewOrderEmail(Long)} in the background. If this
 * method throws, the worker retries the row later with back-off.
 */
@Service
public class AdminOrderEmailService {

    public static final String EVENT_TYPE = "NEW_ORDER_ADMIN_EMAIL";

    private static final Logger log = LoggerFactory.getLogger(AdminOrderEmailService.class);
    private static final DateTimeFormatter PLACED_AT = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);

    private final ObjectProvider<JavaMailSender> mailSenders;
    private final OrderRepository orderRepository;
    private final TransactionTemplate readOnlyTx;
    private final RestClient userRestClient;
    private final String frontendUrl;
    private final String fromAddress;
    private final String smtpHost;
    private final String smtpUsername;

    public AdminOrderEmailService(ObjectProvider<JavaMailSender> mailSenders,
            OrderRepository orderRepository,
            PlatformTransactionManager transactionManager,
            @Value("${services.user.url:http://localhost:8081}") String userServiceUrl,
            @Value("${app.frontend-url:http://localhost:4200}") String frontendUrl,
            @Value("${app.mail.from:}") String fromAddress,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${spring.mail.username:}") String smtpUsername) {
        this.mailSenders = mailSenders;
        this.orderRepository = orderRepository;
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
        this.userRestClient = OrderService.createRestClient(userServiceUrl);
        this.frontendUrl = frontendUrl.replaceAll("/$", "");
        this.fromAddress = fromAddress;
        this.smtpHost = smtpHost;
        this.smtpUsername = smtpUsername;
    }

    /** Sends one email to every admin who wants new-order emails (all in BCC). Throws to ask for a retry. */
    public void sendNewOrderEmail(Long orderId) throws Exception {
        JavaMailSender sender = mailSenders.getIfAvailable();
        if (sender == null || fromAddress.isBlank() || smtpHost.isBlank() || smtpUsername.isBlank()) {
            log.warn("New-order admin email for orderId={} skipped: mail is not configured.", orderId);
            return;
        }

        List<String> recipients = fetchRecipients();
        if (recipients.isEmpty()) {
            log.info("New-order admin email for orderId={} skipped: no admin has an email with new-order emails on.", orderId);
            return;
        }

        // Read the order (items and personalisation are lazy) in a short read-only transaction.
        Content content = readOnlyTx.execute(status -> orderRepository.findById(orderId).map(this::build).orElse(null));
        if (content == null) {
            log.warn("New-order admin email skipped: orderId={} no longer exists.", orderId);
            return;
        }

        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(fromAddress, "Craftora 3D Orders");
        helper.setTo(fromAddress);                       // admins go in BCC, so they never see each other's address
        helper.setBcc(recipients.toArray(String[]::new));
        helper.setSubject(content.subject());
        helper.setText(content.plainText(), content.html());
        sender.send(message);
        log.info("New-order admin email sent for orderId={} to {} admin(s).", orderId, recipients.size());
    }

    private List<String> fetchRecipients() {
        NotificationEmails body = userRestClient.get()
                .uri("/api/internal/admin-notifications/new-order-emails")
                .retrieve()
                .body(NotificationEmails.class);
        if (body == null || body.emails() == null) return List.of();
        return body.emails().stream().filter(e -> e != null && !e.isBlank()).distinct().toList();
    }

    private Content build(Order order) {
        boolean paid = OrderPaymentStatus.PAID.equalsIgnoreCase(order.getPaymentStatus());
        String payment = paid ? "Paid online" : "Cash on delivery";
        String total = money(order.getTotalAmount());
        String orderUrl = frontendUrl + "/admin/orders";
        String placed = order.getCreatedAt() == null ? "" : order.getCreatedAt().format(PLACED_AT);
        List<OrderItem> items = order.getItems() == null ? List.of() : order.getItems();
        int units = items.stream().mapToInt(OrderItem::getQuantity).sum();

        StringBuilder text = new StringBuilder();
        text.append("New order #").append(order.getId()).append(" received").append(placed.isEmpty() ? "" : " on " + placed).append(".\n\n")
            .append("Customer: ").append(nz(order.getCustomerName())).append('\n')
            .append("Phone: ").append(nz(order.getCustomerPhone())).append('\n')
            .append("Email: ").append(nz(order.getCustomerEmail())).append('\n')
            .append("Ship to: ").append(nz(order.getShippingAddress())).append("\n\nItems:\n");

        StringBuilder rows = new StringBuilder();
        for (OrderItem item : items) {
            BigDecimal line = item.getUnitPrice() == null ? BigDecimal.ZERO
                    : item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            text.append("- ").append(nz(item.getProductName())).append(" x ").append(item.getQuantity())
                .append(" = ").append(money(line));
            if (item.isGiftWrap()) text.append(" (gift wrap)");
            text.append('\n');

            StringBuilder details = new StringBuilder();
            if (item.getSelectedColor() != null && !item.getSelectedColor().isBlank()) {
                details.append(detail("Colour", item.getSelectedColor()));
            }
            if (item.getCustomization() != null) {
                for (OrderItemCustomization c : item.getCustomization()) {
                    String label = nz(c.getLabel()) + (c.getUnit() != null && item.getQuantity() > 1 ? " (item " + c.getUnit() + ")" : "");
                    details.append(detail(label, c.getValue()));
                    text.append("    ").append(label).append(": ").append(nz(c.getValue())).append('\n');
                }
            }
            if (item.isGiftWrap()) {
                details.append("<div style=\"margin-top:4px;font-size:12px;color:#b45309;font-weight:700;\">Gift wrap</div>");
            }

            rows.append("<tr><td style=\"padding:12px 0;border-bottom:1px solid #edf1f4;vertical-align:top;\">")
                .append("<div style=\"font-size:14px;font-weight:700;color:#172033;\">").append(esc(item.getProductName())).append("</div>")
                .append(details)
                .append("</td><td style=\"padding:12px 0 12px 10px;border-bottom:1px solid #edf1f4;vertical-align:top;text-align:center;font-size:14px;color:#526174;white-space:nowrap;\">× ")
                .append(item.getQuantity())
                .append("</td><td style=\"padding:12px 0 12px 10px;border-bottom:1px solid #edf1f4;vertical-align:top;text-align:right;font-size:14px;color:#172033;white-space:nowrap;\">")
                .append(esc(money(line))).append("</td></tr>");
        }

        StringBuilder summary = new StringBuilder();
        summary.append(summaryRow("Delivery", money(order.getDeliveryFee())));
        if (order.getGiftWrapFee().signum() > 0) {
            summary.append(summaryRow("Gift wrap (" + order.getGiftWrapCount() + ")", money(order.getGiftWrapFee())));
        }
        if (order.getDiscountAmount() != null && order.getDiscountAmount().signum() > 0) {
            String code = order.getCouponCode() == null || order.getCouponCode().isBlank() ? "" : " (" + order.getCouponCode() + ")";
            summary.append(summaryRow("Discount" + code, "− " + money(order.getDiscountAmount())));
        }
        text.append("\nPayment: ").append(payment).append("\nTotal: ").append(total)
            .append("\n\nOpen in admin: ").append(orderUrl).append('\n');

        String badgeBg = paid ? "#e8f8f5" : "#fff4e5";
        String badgeFg = paid ? "#008f80" : "#b45309";

        String html = """
                <!doctype html>
                <html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1.0"><title>New order</title></head>
                <body style="margin:0;padding:0;background:#f2f6f7;font-family:Arial,Helvetica,sans-serif;color:#172033;">
                  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="background:#f2f6f7;padding:32px 14px;"><tr><td align="center">
                    <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="max-width:580px;background:#fff;border:1px solid #e2e8ee;border-radius:18px;overflow:hidden;">
                      <tr><td style="padding:22px 32px;border-bottom:1px solid #edf1f4;">
                        <div style="font-size:20px;font-weight:800;letter-spacing:-.4px;color:#172033;">Craftora <span style="color:#00a896;">3D</span> <span style="font-size:13px;font-weight:600;color:#8a96a5;">Admin</span></div>
                      </td></tr>
                      <tr><td style="padding:30px 32px 8px;">
                        <span style="display:inline-block;padding:6px 11px;border-radius:999px;background:{badgeBg};color:{badgeFg};font-size:12px;font-weight:700;">{payment}</span>
                        <h1 style="margin:16px 0 6px;font-size:24px;line-height:1.3;color:#172033;">New order #{orderId}</h1>
                        <p style="margin:0;font-size:14px;color:#718096;">{placed}{units} item(s) · <strong style="color:#172033;">{total}</strong></p>
                      </td></tr>
                      <tr><td style="padding:20px 32px 4px;">
                        <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="background:#f7fafb;border:1px solid #e5ecef;border-radius:12px;">
                          <tr><td style="padding:14px 16px 4px;font-size:15px;font-weight:700;color:#172033;">{customer}</td></tr>
                          <tr><td style="padding:0 16px 2px;font-size:14px;color:#526174;">{phone} &nbsp;|&nbsp; {email}</td></tr>
                          <tr><td style="padding:6px 16px 14px;font-size:13px;line-height:1.6;color:#718096;">{address}</td></tr>
                        </table>
                      </td></tr>
                      <tr><td style="padding:10px 32px 0;">
                        <table role="presentation" width="100%" cellspacing="0" cellpadding="0">{rows}</table>
                      </td></tr>
                      <tr><td style="padding:8px 32px 0;">
                        <table role="presentation" width="100%" cellspacing="0" cellpadding="0">{summary}
                          <tr><td style="padding:10px 0 0;font-size:15px;font-weight:800;color:#172033;">Total</td><td style="padding:10px 0 0;text-align:right;font-size:17px;font-weight:800;color:#008f80;">{total}</td></tr>
                        </table>
                      </td></tr>
                      <tr><td style="padding:26px 32px 30px;">
                        <table role="presentation" cellspacing="0" cellpadding="0"><tr><td style="border-radius:10px;background:#00a896;"><a href="{orderUrl}" style="display:inline-block;padding:13px 22px;color:#fff;text-decoration:none;font-size:15px;font-weight:700;">Open in admin</a></td></tr></table>
                      </td></tr>
                      <tr><td style="padding:16px 32px;background:#f8fafb;border-top:1px solid #edf1f4;font-size:12px;line-height:1.6;color:#8a96a5;">You get this because "New order emails" is on for your admin account. Turn it off in Admin → Users.</td></tr>
                    </table>
                  </td></tr></table>
                </body></html>
                """
                .replace("{badgeBg}", badgeBg)
                .replace("{badgeFg}", badgeFg)
                .replace("{payment}", esc(payment))
                .replace("{orderId}", String.valueOf(order.getId()))
                .replace("{placed}", placed.isEmpty() ? "" : esc(placed) + " · ")
                .replace("{units}", String.valueOf(units))
                .replace("{customer}", esc(order.getCustomerName()))
                .replace("{phone}", esc(order.getCustomerPhone()))
                .replace("{email}", esc(order.getCustomerEmail()))
                .replace("{address}", esc(order.getShippingAddress()))
                .replace("{orderUrl}", esc(orderUrl))
                .replace("{rows}", rows.toString())
                .replace("{summary}", summary.toString())
                .replace("{total}", esc(total));

        String subject = "New order #" + order.getId() + " · " + total + " · " + (paid ? "Paid" : "COD");
        return new Content(subject, text.toString(), html);
    }

    private static String detail(String label, String value) {
        return "<div style=\"margin-top:3px;font-size:12px;color:#718096;\">" + esc(label) + ": <span style=\"color:#172033;\">"
                + esc(value) + "</span></div>";
    }

    private static String summaryRow(String label, String value) {
        return "<tr><td style=\"padding:8px 0 0;font-size:14px;color:#526174;\">" + esc(label)
                + "</td><td style=\"padding:8px 0 0;text-align:right;font-size:14px;color:#172033;\">" + esc(value) + "</td></tr>";
    }

    private static String money(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
        String s = value.stripTrailingZeros().scale() <= 0 ? value.setScale(0).toPlainString() : value.toPlainString();
        return "₹" + s;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String esc(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    public record NotificationEmails(List<String> emails) {}

    private record Content(String subject, String plainText, String html) {}
}
