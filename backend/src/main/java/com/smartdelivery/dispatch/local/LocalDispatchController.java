package com.smartdelivery.dispatch.local;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import java.util.UUID;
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
    private final LocalIdentity identity;
    private final LocalDispatchService dispatch;

    LocalDispatchController(LocalIdentity identity, LocalDispatchService dispatch) {
        this.identity = identity;
        this.dispatch = dispatch;
    }

    enum Vehicle { BICYCLE, MOTORCYCLE, CAR }
    enum RequiredVehicle { ANY, BICYCLE, MOTORCYCLE, CAR }
    enum OfferAction { ACCEPT, REJECT }
    enum DeliveryAction { WITHDRAW, PICKUP, COMPLETE, CANCEL }
    record Registration(@NotNull Vehicle vehicle,
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{32,128}") String token) {}
    record Availability(@NotNull Boolean online) {}
    record Point(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon) {}
    record CreateDelivery(@NotNull UUID orderId, @Valid @NotNull Point pickup,
            @Valid @NotNull Point dropoff, @NotNull OffsetDateTime readyAt,
            RequiredVehicle requiredVehicle) {
        CreateDelivery {
            if (requiredVehicle == null) {
                requiredVehicle = RequiredVehicle.ANY;
            }
        }
    }

    @PostMapping("/drivers")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<JsonNode> register(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody Registration body) {
        var actor = identity.authenticate(auth);
        actor.requireOperator(true);
        return dispatch.command(actor, "register", key, body, HttpStatus.CREATED,
                () -> dispatch.register(body.vehicle(), identity.driverCredentialHash(body.token())));
    }

    @PutMapping("/drivers/me/availability")
    ResponseEntity<JsonNode> availability(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody Availability body) {
        var actor = identity.authenticate(auth);
        actor.requireOperator(false);
        return dispatch.command(actor, "availability", key, body, HttpStatus.OK,
                () -> dispatch.availability(actor.id(), body.online()));
    }

    @PostMapping("/deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<JsonNode> create(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @Valid @RequestBody CreateDelivery body) {
        var actor = identity.authenticate(auth);
        actor.requireOperator(true);
        return dispatch.command(actor, "createDelivery", key, body, HttpStatus.CREATED,
                () -> dispatch.create(body, actor.id()));
    }

    @GetMapping("/deliveries/{id}")
    Object delivery(@RequestHeader(name = AUTH, required = false) String auth, @PathVariable UUID id) {
        return dispatch.delivery(id, identity.authenticate(auth));
    }

    @GetMapping("/drivers/me/offers")
    Object offers(@RequestHeader(name = AUTH, required = false) String auth) {
        var actor = identity.authenticate(auth);
        actor.requireOperator(false);
        return dispatch.offers(actor.id());
    }

    @PostMapping("/offers/{id}/{action:accept|reject}")
    ResponseEntity<JsonNode> decide(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @PathVariable UUID id, @PathVariable String action) {
        var actor = identity.authenticate(auth);
        actor.requireOperator(false);
        return dispatch.command(actor, action, key, id, HttpStatus.OK,
                () -> dispatch.decide(id, actor, OfferAction.valueOf(action.toUpperCase(java.util.Locale.ROOT))));
    }

    @PostMapping("/deliveries/{id}/{action:withdraw|pickup|complete|cancel}")
    ResponseEntity<JsonNode> transition(@RequestHeader(name = AUTH, required = false) String auth,
            @RequestHeader(KEY) String key, @PathVariable UUID id, @PathVariable String action) {
        var actor = identity.authenticate(auth);
        var transition = DeliveryAction.valueOf(action.toUpperCase(java.util.Locale.ROOT));
        actor.requireOperator(transition == DeliveryAction.CANCEL);
        return dispatch.command(actor, action, key, id, HttpStatus.OK,
                () -> dispatch.transition(id, actor, transition));
    }
}
