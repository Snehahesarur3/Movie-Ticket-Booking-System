package com.example.ticketing.hold;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Temporary seat holds in Redis.
 *
 * One key per seat:   hold:seat:{showId}:{seatId}  ->  holderId   (expires automatically)
 * One key per buyer:  hold:session:{showId}:{holderId}            (one countdown for all their seats)
 * One sorted set:     hold:expiry  (member "showId:seatId:holderId", score = expiry time)
 *                     used to tell other viewers when a hold has expired.
 *
 * Holding several seats is done in ONE Lua script, which Redis runs atomically:
 * either every requested seat becomes yours, or none do. Two buyers can never split a request.
 */
@Service
public class SeatHoldService {

    static final String EXPIRY_SET = "hold:expiry";

    /** Returns 0 on success, or the 1-based index of the first seat that someone else holds. */
    private static final RedisScript<Long> HOLD_SCRIPT = new DefaultRedisScript<>("""
            for i, key in ipairs(KEYS) do
              local owner = redis.call('GET', key)
              if owner and owner ~= ARGV[1] then
                return i
              end
            end
            for i, key in ipairs(KEYS) do
              redis.call('SET', key, ARGV[1], 'PX', ARGV[2])
            end
            return 0
            """, Long.class);

    /** Deletes only the keys this holder owns. Returns how many were released. */
    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            local released = 0
            for i, key in ipairs(KEYS) do
              if redis.call('GET', key) == ARGV[1] then
                redis.call('DEL', key)
                released = released + 1
              end
            end
            return released
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration holdTtl;

    public SeatHoldService(StringRedisTemplate redis, @Value("${app.hold.ttl-seconds:300}") long ttlSeconds) {
        this.redis = redis;
        this.holdTtl = Duration.ofSeconds(ttlSeconds);
    }

    /**
     * Holds the given seats for this buyer. All seats share the buyer's session countdown,
     * so adding a seat later doesn't reset or extend the timer.
     *
     * @return the hold expiry time, or the id of a seat that's already taken
     */
    public HoldOutcome hold(Long showId, String holderId, List<Long> seatIds) {
        long ttlMillis = sessionTtlMillis(showId, holderId);
        List<String> keys = seatIds.stream().map(id -> seatKey(showId, id)).toList();

        Long result = redis.execute(HOLD_SCRIPT, keys, holderId, String.valueOf(ttlMillis));
        if (result == null || result != 0) {
            Long conflict = result == null ? seatIds.get(0) : seatIds.get(result.intValue() - 1);
            return HoldOutcome.conflict(conflict);
        }

        Instant expiresAt = Instant.now().plusMillis(ttlMillis);
        for (Long seatId : seatIds) {
            redis.opsForZSet().add(EXPIRY_SET, member(showId, seatId, holderId), expiresAt.toEpochMilli());
        }
        return HoldOutcome.held(expiresAt);
    }

    public int release(Long showId, String holderId, List<Long> seatIds) {
        if (seatIds.isEmpty()) {
            return 0;
        }
        List<String> keys = seatIds.stream().map(id -> seatKey(showId, id)).toList();
        Long released = redis.execute(RELEASE_SCRIPT, keys, holderId);
        for (Long seatId : seatIds) {
            redis.opsForZSet().remove(EXPIRY_SET, member(showId, seatId, holderId));
        }
        return released == null ? 0 : released.intValue();
    }

    /** Ends the buyer's countdown (used when they have no seats left, or after booking). */
    public void endSession(Long showId, String holderId) {
        redis.delete(sessionKey(showId, holderId));
    }

    /** Who holds each of these seats right now (seats nobody holds are left out). */
    public Map<Long, String> holders(Long showId, List<Long> seatIds) {
        Map<Long, String> result = new HashMap<>();
        if (seatIds.isEmpty()) {
            return result;
        }
        List<String> owners = redis.opsForValue().multiGet(seatIds.stream().map(id -> seatKey(showId, id)).toList());
        if (owners == null) {
            return result;
        }
        for (int i = 0; i < seatIds.size(); i++) {
            if (owners.get(i) != null) {
                result.put(seatIds.get(i), owners.get(i));
            }
        }
        return result;
    }

    public boolean isHeldBy(Long showId, Long seatId, String holderId) {
        return holderId.equals(redis.opsForValue().get(seatKey(showId, seatId)));
    }

    public Optional<Instant> sessionExpiry(Long showId, String holderId) {
        Long ttl = redis.getExpire(sessionKey(showId, holderId), TimeUnit.MILLISECONDS);
        return ttl != null && ttl > 0 ? Optional.of(Instant.now().plusMillis(ttl)) : Optional.empty();
    }

    /** A short, one-way tag for a holder, safe to broadcast (the real holderId is like a password). */
    public static String tagOf(String holderId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(holderId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private long sessionTtlMillis(Long showId, String holderId) {
        String key = sessionKey(showId, holderId);
        Boolean created = redis.opsForValue().setIfAbsent(key, "1", holdTtl);
        if (Boolean.TRUE.equals(created)) {
            return holdTtl.toMillis();
        }
        Long remaining = redis.getExpire(key, TimeUnit.MILLISECONDS);
        if (remaining == null || remaining < 1000) {           // about to expire: start a fresh countdown
            redis.opsForValue().set(key, "1", holdTtl);
            return holdTtl.toMillis();
        }
        return remaining;
    }

    static String seatKey(Long showId, Long seatId) {
        return "hold:seat:" + showId + ":" + seatId;
    }

    private static String sessionKey(Long showId, String holderId) {
        return "hold:session:" + showId + ":" + holderId;
    }

    static String member(Long showId, Long seatId, String holderId) {
        return showId + ":" + seatId + ":" + holderId;
    }

    public record HoldOutcome(boolean success, Instant expiresAt, Long conflictingSeatId) {

        static HoldOutcome held(Instant expiresAt) {
            return new HoldOutcome(true, expiresAt, null);
        }

        static HoldOutcome conflict(Long seatId) {
            return new HoldOutcome(false, null, seatId);
        }
    }
}
