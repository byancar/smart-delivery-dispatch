package com.smartdelivery.dispatch.local.controller;

import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.DispatchFailure.Kind;
import com.smartdelivery.dispatch.local.model.DispatchModels.CreateDelivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.DecisionReport;
import com.smartdelivery.dispatch.local.model.DispatchModels.DeliveryAction;
import com.smartdelivery.dispatch.local.model.DispatchModels.OfferAction;
import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.model.DispatchModels.RequiredVehicle;
import com.smartdelivery.dispatch.local.model.DispatchModels.Vehicle;
import com.smartdelivery.dispatch.local.service.LocalDispatchService;
import com.smartdelivery.dispatch.local.service.LocalDispatchService.CommandResult;
import com.smartdelivery.dispatch.local.service.LocalIdentity;
import com.smartdelivery.dispatch.local.service.LocationService;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import com.smartdelivery.dispatch.messaging.service.MessagingService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@SecurityScheme(name = "demoBearer", type = SecuritySchemeType.HTTP, scheme = "bearer")
@SecurityRequirement(name = "demoBearer")
@RestController
@Profile("demo")
@RequestMapping("/api/v1")
class LocalDispatchController {
    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String KEY = "Idempotency-Key";
    // PostgreSQL TIMESTAMPTZ starts at Julian day zero and stores microseconds.
    private static final Instant MIN_READY_AT = Instant.parse("-4713-11-24T00:00:00Z");
    private static final Instant READY_AT_LIMIT = Instant.parse("+294277-01-01T00:00:00Z").minusNanos(500);
    private final LocalIdentity identity;
    private final LocalDispatchService dispatch;
    private final LocationService locations;
    private final Optional<MessagingService> messaging;

    LocalDispatchController(LocalIdentity identity, LocalDispatchService dispatch, LocationService locations,
            Optional<MessagingService> messaging) {
        this.messaging = messaging;
        this.identity = identity;
        this.dispatch = dispatch;
        this.locations = locations;
    }

    record Registration(@NotNull Vehicle vehicle,
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{32,128}") String token) {}
    record Availability(@NotNull Boolean online) {}
    record LocationRequest(@NotNull UUID sessionId, @NotNull @Min(0) Long sequence,
            @NotNull Instant capturedAt,
            @NotNull @DecimalMin("-85.05112878") @DecimalMax("85.05112878") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon) {}
    record PointRequest(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon) {}
    record DeliveryRequest(@NotNull UUID orderId, @Valid @NotNull PointRequest pickup,
            @Valid @NotNull PointRequest dropoff, @NotNull OffsetDateTime readyAt,
            RequiredVehicle requiredVehicle) {
        DeliveryRequest {
            if (requiredVehicle == null) {
                requiredVehicle = RequiredVehicle.ANY;
            }
        }
    }

    private ResponseEntity<JsonNode> respond(CommandResult result) {
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @PostMapping("/drivers")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<JsonNode> register(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody Registration body) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, true);
        return respond(dispatch.command(actor, "register", key, body, HttpStatus.CREATED.value(),
                () -> dispatch.register(body.vehicle(), identity.driverCredentialHash(body.token()))));
    }

    @PutMapping("/drivers/me/availability")
    ResponseEntity<JsonNode> availability(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody Availability body) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, false);
        return respond(dispatch.command(actor, "availability", key, body, HttpStatus.OK.value(),
                () -> dispatch.availability(actor.id(), body.online())));
    }

    @PutMapping("/drivers/me/location")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Object location(@RequestHeader(name = AUTH, required = false) String auth,
            @Valid @RequestBody LocationRequest body) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, false);
        if (messaging.isPresent()) {
            return messaging.get().enqueue(actor.id(), body.sessionId(), body.sequence(), body.capturedAt(),
                    new Point(body.lat(), body.lon()));
        }
        return locations.ingest(actor, body.sessionId(), body.sequence(), body.capturedAt(),
                new Point(body.lat(), body.lon()));
    }

    @GetMapping("/drivers/me/location")
    Object latestLocation(@RequestHeader(name = AUTH, required = false) String auth) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, false);
        return locations.latest(actor.id());
    }

    @GetMapping("/dispatch/snapshot")
    Object dispatchSnapshot(@RequestHeader(name = AUTH, required = false) String auth) {
        identity.requireRole(identity.authenticate(auth), true);
        return dispatch.dashboard();
    }

    @PostMapping("/deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<JsonNode> create(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody DeliveryRequest body) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, true);
        Instant readyAt = body.readyAt().toInstant();
        if (readyAt.isBefore(MIN_READY_AT) || !readyAt.isBefore(READY_AT_LIMIT)) {
            throw new DispatchFailure(Kind.INVALID, "INVALID_REQUEST", "readyAt is outside the supported timestamp range");
        }
        var input = new CreateDelivery(body.orderId(),
                new Point(body.pickup().lat(), body.pickup().lon()),
                new Point(body.dropoff().lat(), body.dropoff().lon()),
                body.readyAt(), body.requiredVehicle());
        return respond(dispatch.command(actor, "createDelivery", key, input, HttpStatus.CREATED.value(),
                () -> dispatch.create(input, actor.id())));
    }

    @GetMapping("/deliveries/{id}")
    Object delivery(@RequestHeader(name = AUTH, required = false) String auth, @PathVariable UUID id) {
        return dispatch.delivery(id, identity.authenticate(auth));
    }

    @GetMapping("/drivers/me/offers")
    Object offers(@RequestHeader(name = AUTH, required = false) String auth) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, false);
        return dispatch.offers(actor.id());
    }

    @GetMapping("/dispatch/{id}/decisions")
    DecisionReport decisions(@RequestHeader(name = AUTH, required = false) String auth, @PathVariable UUID id) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, true);
        return dispatch.decisions(id);
    }

    @PostMapping("/offers/{id}/{action:accept|reject}")
    ResponseEntity<JsonNode> decide(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @PathVariable UUID id, @PathVariable String action) {
        var actor = identity.authenticate(auth);
        identity.requireRole(actor, false);
        return respond(dispatch.command(actor, action, key, id, HttpStatus.OK.value(),
                () -> dispatch.decide(id, actor, OfferAction.valueOf(action.toUpperCase(java.util.Locale.ROOT)))));
    }

    @PostMapping("/deliveries/{id}/{action:withdraw|pickup|complete|cancel}")
    ResponseEntity<JsonNode> transition(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @PathVariable UUID id, @PathVariable String action) {
        var actor = identity.authenticate(auth);
        var transition = DeliveryAction.valueOf(action.toUpperCase(java.util.Locale.ROOT));
        identity.requireRole(actor, transition == DeliveryAction.CANCEL);
        return respond(dispatch.transitionCommand(id, actor, action, key, transition));
    }
}
