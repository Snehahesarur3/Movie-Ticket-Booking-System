package com.example.ticketing.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Talks to the PayGate payment gateway (the separate Payment-Gateway project, port 8080).
 * The booking reference is used as PayGate's Idempotency-Key, so retrying a payment for the
 * same booking can never charge the customer twice.
 */
@Component
public class PaymentGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentGatewayClient.class);
    private static final Pattern DETAIL = Pattern.compile("\"detail\"\\s*:\\s*\"([^\"]*)\"");

    private final RestClient http;

    public PaymentGatewayClient(@Value("${app.payment.gateway-url}") String baseUrl,
                                @Value("${app.payment.api-key}") String apiKey) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader("X-Api-Key", apiKey)
                .build();
    }

    /** Creates and authorizes a payment. Amount in paise. */
    public GatewayPayment createPayment(String bookingReference, long amountPaise, String paymentToken) {
        try {
            return http.post()
                    .uri("/v1/payments")
                    .header("Idempotency-Key", "booking-" + bookingReference)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreatePaymentRequest(amountPaise, "INR", bookingReference, paymentToken))
                    .retrieve()
                    .body(GatewayPayment.class);
        } catch (RestClientResponseException e) {
            throw new PaymentRejectedException(detailOf(e, "The payment was rejected"));
        } catch (ResourceAccessException e) {
            log.warn("PayGate unreachable: {}", e.getMessage());
            throw new PaymentGatewayUnavailableException();
        }
    }

    /** Captures an authorized payment (moves the money). Safe to call twice: PayGate returns the captured payment. */
    public GatewayPayment capture(UUID paymentId) {
        try {
            return http.post()
                    .uri("/v1/payments/{id}/capture", paymentId)
                    .retrieve()
                    .body(GatewayPayment.class);
        } catch (RestClientResponseException e) {
            throw new PaymentRejectedException(detailOf(e, "The payment could not be captured"));
        } catch (ResourceAccessException e) {
            log.warn("PayGate unreachable during capture: {}", e.getMessage());
            throw new PaymentGatewayUnavailableException();
        }
    }

    private static String detailOf(RestClientResponseException e, String fallback) {
        Matcher m = DETAIL.matcher(e.getResponseBodyAsString());
        return m.find() ? m.group(1) : fallback;
    }

    record CreatePaymentRequest(long amount, String currency, String customerReference, String paymentToken) {
    }

    /** Mirrors PayGate's payment response. */
    public record GatewayPayment(UUID id, long amount, String currency, String status, long fee, long refundedAmount,
                                 String customerReference, String bankReference, String failureReason,
                                 Instant createdAt, Instant updatedAt) {
    }

    public static class PaymentGatewayUnavailableException extends RuntimeException {
        public PaymentGatewayUnavailableException() {
            super("The payment service is unavailable. Please try again in a moment.");
        }
    }

    public static class PaymentRejectedException extends RuntimeException {
        public PaymentRejectedException(String message) {
            super(message);
        }
    }
}
