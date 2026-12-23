package com.example.ticketing.payment;

import com.example.ticketing.booking.BookingService;
import com.example.ticketing.booking.ProcessedPaymentEvent;
import com.example.ticketing.booking.ProcessedPaymentEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Receives payment events from PayGate. Every request is:
 *   1. verified: HMAC-SHA256 of the raw body with our webhook secret, compared in constant time
 *   2. de-duplicated: PayGate delivers at-least-once, so the event id is remembered after processing
 *   3. applied: through the same locked, idempotent state changes as checkout
 * Returning a non-2xx status makes PayGate retry later (its Kafka retry topics), so a temporary
 * problem here never loses a payment.
 */
@RestController
public class PaymentWebhookController {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookController.class);
    // The envelope is {"id":"…","type":"payment.authorized",…,"data":{"paymentId":"…",…}}
    private static final Pattern TYPE = Pattern.compile("\"type\"\\s*:\\s*\"([a-z.]+)\"");
    private static final Pattern PAYMENT_ID = Pattern.compile("\"paymentId\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");

    private final BookingService bookings;
    private final ProcessedPaymentEventRepository processed;
    private final byte[] secret;

    public PaymentWebhookController(BookingService bookings, ProcessedPaymentEventRepository processed,
                                    @Value("${app.payment.webhook-secret}") String secret) {
        this.bookings = bookings;
        this.processed = processed;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/api/payments/webhook")
    public ResponseEntity<String> receive(@RequestBody String body,
                                          @RequestHeader(value = "X-Gateway-Signature", required = false) String signature,
                                          @RequestHeader(value = "X-Gateway-Event-Id", required = false) String eventId) {
        if (signature == null || !MessageDigest.isEqual(
                hmac(body).getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8))) {
            log.warn("Rejected webhook with a missing or invalid signature");
            return ResponseEntity.status(401).body("invalid signature");
        }
        if (eventId == null || eventId.isBlank()) {
            return ResponseEntity.badRequest().body("missing event id");
        }
        if (processed.existsById(eventId)) {
            return ResponseEntity.ok("duplicate");
        }

        String type = find(TYPE, body);
        String paymentId = find(PAYMENT_ID, body);
        if (type == null || paymentId == null) {
            return ResponseEntity.badRequest().body("unrecognised payload");
        }

        UUID id = UUID.fromString(paymentId);
        switch (type) {
            case "payment.authorized" -> bookings.onPaymentAuthorized(id);
            case "payment.captured" -> bookings.onPaymentCaptured(id);
            case "payment.failed" -> bookings.onPaymentFailed(id);
            default -> log.debug("Ignoring {} for payment {}", type, id);   // refunds etc. not used yet
        }

        try {
            processed.save(new ProcessedPaymentEvent(eventId, type));
        } catch (DataIntegrityViolationException ignored) {
            // processed concurrently by another delivery of the same event: fine, the handlers are idempotent
        }
        log.info("Webhook {} {} handled for payment {}", eventId, type, id);
        return ResponseEntity.ok("ok");
    }

    private String hmac(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String find(Pattern pattern, String body) {
        Matcher m = pattern.matcher(body);
        return m.find() ? m.group(1) : null;
    }
}
