package com.smartdelivery.dispatch.local.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdelivery.dispatch.local.model.LocationIndexUnavailableException;
import com.smartdelivery.dispatch.local.model.LocationModels.IngestOutcome;
import com.smartdelivery.dispatch.local.model.LocationModels.LocationResult;
import com.smartdelivery.dispatch.local.model.LocationModels.LocationUpdate;
import com.smartdelivery.dispatch.local.model.LocationModels.NearbyCandidate;
import com.smartdelivery.dispatch.local.service.LocationIndex;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * Redis GEO index with one hash-tagged keyspace per city. GEO and capture-time
 * structures are changed together by Lua scripts. A session generation from
 * PostgreSQL orders availability changes and prevents a delayed old GPS write
 * from winning after a reconnect.
 */
@Repository
@Profile("demo")
public class RedisGeoLocationIndex implements LocationIndex {
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisGeoLocationIndex.class);

    private static final RedisScript<String> STORE_SCRIPT = script("""
            local storedRaw = redis.call('HGET', KEYS[4], ARGV[1])
            local storedSession = ''
            local storedGeneration = -1
            if storedRaw then
                local s = cjson.decode(storedRaw)
                storedSession = s.s or ''
                storedGeneration = tonumber(s.g) or -1
            end
            local suppliedSession = ARGV[2]
            local suppliedGeneration = tonumber(ARGV[3])
            if suppliedGeneration < storedGeneration then
                return 'SESSION_MISMATCH'
            end
            if suppliedGeneration == storedGeneration and suppliedSession ~= storedSession then
                return 'SESSION_MISMATCH'
            end
            local switching = suppliedSession ~= storedSession
            if switching then
                redis.call('ZREM', KEYS[1], ARGV[1])
                redis.call('ZREM', KEYS[2], ARGV[1])
                redis.call('HDEL', KEYS[3], ARGV[1])
            end
            local clock = redis.call('TIME')
            local now = tonumber(clock[1]) * 1000000 + tonumber(clock[2])
            local captured = tonumber(ARGV[5])
            if captured < now - tonumber(ARGV[8]) then
                return 'STALE_CAPTURE'
            end
            if captured > now + tonumber(ARGV[9]) then
                return 'FUTURE_CAPTURE'
            end
            if not switching then
                local oldRaw = redis.call('HGET', KEYS[3], ARGV[1])
                if oldRaw then
                    local old = cjson.decode(oldRaw)
                    if old.s == suppliedSession and tonumber(ARGV[4]) <= tonumber(old.q) then
                        redis.call('HSET', KEYS[4], ARGV[1],
                            cjson.encode({s = suppliedSession, g = suppliedGeneration}))
                        return 'OUT_OF_ORDER'
                    end
                end
            end
            local meta = {
                s = suppliedSession,
                g = suppliedGeneration,
                q = tonumber(ARGV[4]),
                c = ARGV[5],
                la = tonumber(ARGV[7]),
                lo = tonumber(ARGV[6])
            }
            redis.call('HSET', KEYS[4], ARGV[1],
                cjson.encode({s = suppliedSession, g = suppliedGeneration}))
            redis.call('HSET', KEYS[3], ARGV[1], cjson.encode(meta))
            redis.call('ZADD', KEYS[2], captured, ARGV[1])
            redis.call('GEOADD', KEYS[1], ARGV[6], ARGV[7], ARGV[1])
            return 'ACCEPTED'
            """);

    private static final RedisScript<String> SESSION_SCRIPT = script("""
            local storedRaw = redis.call('HGET', KEYS[4], ARGV[1])
            local storedSession = ''
            local storedGeneration = -1
            if storedRaw then
                local s = cjson.decode(storedRaw)
                storedSession = s.s or ''
                storedGeneration = tonumber(s.g) or -1
            end
            local target = ARGV[2]
            local generation = tonumber(ARGV[3])
            if generation < storedGeneration then
                return 'STALE_SESSION'
            end
            if target ~= '' and target ~= storedSession and generation <= storedGeneration then
                return 'STALE_SESSION'
            end
            if target == storedSession then
                redis.call('HSET', KEYS[4], ARGV[1], cjson.encode({s = target, g = generation}))
                return 'SAME_SESSION'
            end
            redis.call('ZREM', KEYS[1], ARGV[1])
            redis.call('ZREM', KEYS[2], ARGV[1])
            redis.call('HDEL', KEYS[3], ARGV[1])
            redis.call('HSET', KEYS[4], ARGV[1], cjson.encode({s = target, g = generation}))
            if target == '' then
                return 'CLOSED'
            end
            return 'NEW_SESSION'
            """);

    private static final RedisScript<String> NEARBY_SCRIPT = script("""
            local clock = redis.call('TIME')
            local now = tonumber(clock[1]) * 1000000 + tonumber(clock[2])
            local cutoff = now - tonumber(ARGV[4])
            local future = now + tonumber(ARGV[5])
            local stale = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', cutoff)
            for _, driverId in ipairs(stale) do
                redis.call('ZREM', KEYS[1], driverId)
                redis.call('ZREM', KEYS[2], driverId)
                redis.call('HDEL', KEYS[3], driverId)
            end
            local entries = redis.call('GEOSEARCH', KEYS[1], 'FROMLONLAT', ARGV[1], ARGV[2],
                'BYRADIUS', ARGV[3], 'm', 'ASC', 'WITHDIST')
            local result = {}
            for _, entry in ipairs(entries) do
                local driverId = entry[1]
                local distance = tonumber(entry[2])
                local metaRaw = redis.call('HGET', KEYS[3], driverId)
                local sessionRaw = redis.call('HGET', KEYS[4], driverId)
                local valid = false
                local meta = nil
                if metaRaw and sessionRaw then
                    local okMeta, decoded = pcall(cjson.decode, metaRaw)
                    local okSession, session = pcall(cjson.decode, sessionRaw)
                    if okMeta and okSession then
                        local captured = tonumber(decoded.c)
                        local score = tonumber(redis.call('ZSCORE', KEYS[2], driverId))
                        if decoded.s == session.s and decoded.s ~= ''
                            and captured == score and captured >= cutoff and captured <= future then
                            valid = true
                            meta = decoded
                        end
                    end
                end
                if valid then
                    table.insert(result, {
                        driverId = driverId,
                        distanceMeters = distance,
                        sessionId = meta.s,
                        sequence = tonumber(meta.q),
                        generation = tonumber(meta.g),
                        capturedAtMicros = meta.c,
                        lat = tonumber(meta.la),
                        lon = tonumber(meta.lo)
                    })
                else
                    redis.call('ZREM', KEYS[1], driverId)
                    redis.call('ZREM', KEYS[2], driverId)
                    redis.call('HDEL', KEYS[3], driverId)
                end
            end
            return cjson.encode(result)
            """);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final String geoKey;
    private final String capturedKey;
    private final String metadataKey;
    private final String sessionsKey;
    private final long maxAgeMicros;
    private final long maxFutureMicros;

    public RedisGeoLocationIndex(
            StringRedisTemplate redis,
            ObjectMapper json,
            @Value("${dispatch.location.city}") String city,
            @Value("${dispatch.location.max-age-seconds}") long maxAgeSeconds,
            @Value("${dispatch.location.max-future-skew-seconds}") long maxFutureSkewSeconds) {
        if (!city.matches("[a-z0-9-]{1,40}")) {
            throw new IllegalArgumentException("dispatch.location.city must contain lowercase letters, digits or hyphens");
        }
        this.redis = redis;
        this.json = json;
        String prefix = "dispatch:{location-" + city + "}:";
        this.geoKey = prefix + "geo";
        this.capturedKey = prefix + "captured";
        this.metadataKey = prefix + "meta";
        this.sessionsKey = prefix + "sessions";
        this.maxAgeMicros = Math.multiplyExact(maxAgeSeconds, 1_000_000L);
        this.maxFutureMicros = Math.multiplyExact(maxFutureSkewSeconds, 1_000_000L);
    }

    @Override
    public java.util.Optional<LatestLocation> latest(UUID driverId) {
        try {
            String raw = redis.<String, String>opsForHash().get(metadataKey, driverId.toString());
            if (raw == null) {
                return java.util.Optional.empty();
            }
            var point = json.readTree(raw);
            long micros = point.path("c").asLong();
            Instant capturedAt = Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000),
                    Math.floorMod(micros, 1_000_000) * 1_000L);
            return java.util.Optional.of(new LatestLocation(UUID.fromString(point.path("s").asText()),
                    point.path("q").asLong(), capturedAt, point.path("la").asDouble(), point.path("lo").asDouble()));
        } catch (org.springframework.dao.DataAccessException | com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new LocationIndexUnavailableException("Cannot read latest position", failure);
        }
    }

    @Override
    public LocationResult store(LocationUpdate update) {
        String raw = execute(STORE_SCRIPT, List.of(geoKey, capturedKey, metadataKey, sessionsKey),
                update.driverId().toString(),
                update.sessionId().toString(),
                Long.toString(update.generation()),
                Long.toString(update.sequence()),
                Long.toString(capturedAtMicros(update.capturedAt())),
                Double.toString(update.point().lon()),
                Double.toString(update.point().lat()),
                Long.toString(maxAgeMicros),
                Long.toString(maxFutureMicros));
        IngestOutcome outcome;
        try {
            outcome = IngestOutcome.valueOf(raw);
        } catch (RuntimeException error) {
            throw new LocationIndexUnavailableException("Unexpected location index response: " + raw, error);
        }
        return new LocationResult(outcome == IngestOutcome.ACCEPTED, outcome,
                update.sessionId(), update.sequence(), update.capturedAt());
    }

    @Override
    public void synchronizeSession(UUID driverId, UUID sessionId, long generation) {
        String raw = execute(SESSION_SCRIPT, List.of(geoKey, capturedKey, metadataKey, sessionsKey),
                driverId.toString(), sessionId == null ? "" : sessionId.toString(), Long.toString(generation));
        if ("STALE_SESSION".equals(raw)) {
            LOGGER.warn("Ignored older Redis session generation for driver {} ({})", driverId, raw);
        }
    }

    @Override
    public List<NearbyCandidate> nearby(double lat, double lon, int radiusMeters) {
        String raw = execute(NEARBY_SCRIPT, List.of(geoKey, capturedKey, metadataKey, sessionsKey),
                format(lon), format(lat), Integer.toString(radiusMeters),
                Long.toString(maxAgeMicros), Long.toString(maxFutureMicros));
        try {
            JsonNode array = json.readTree(raw);
            if (!array.isArray()) {
                return List.of();
            }
            List<NearbyCandidate> candidates = new ArrayList<>();
            for (JsonNode item : array) {
                long capturedMicros = item.path("capturedAtMicros").asLong();
                Instant capturedAt = Instant.ofEpochSecond(Math.floorDiv(capturedMicros, 1_000_000L),
                        Math.floorMod(capturedMicros, 1_000_000L) * 1_000L);
                candidates.add(new NearbyCandidate(
                        UUID.fromString(item.path("driverId").asText()),
                        item.path("distanceMeters").asDouble(),
                        UUID.fromString(item.path("sessionId").asText()),
                        item.path("sequence").asLong(),
                        item.path("generation").asLong(),
                        capturedAt,
                        item.path("lat").asDouble(),
                        item.path("lon").asDouble()));
            }
            return List.copyOf(candidates);
        } catch (JsonProcessingException | IllegalArgumentException error) {
            throw new LocationIndexUnavailableException("Invalid response from Redis location index", error);
        }
    }

    private String execute(RedisScript<String> script, List<String> keys, String... args) {
        try {
            String result = redis.execute(script, keys, (Object[]) args);
            if (result == null) {
                throw new LocationIndexUnavailableException("Redis location index returned no result", null);
            }
            return result;
        } catch (LocationIndexUnavailableException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new LocationIndexUnavailableException("Redis location index is unavailable", error);
        }
    }

    private static long capturedAtMicros(Instant capturedAt) {
        return Math.addExact(Math.multiplyExact(capturedAt.getEpochSecond(), 1_000_000L),
                capturedAt.getNano() / 1_000L);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.10f", value);
    }

    private static RedisScript<String> script(String source) {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setScriptText(source);
        script.setResultType(String.class);
        return script;
    }
}
