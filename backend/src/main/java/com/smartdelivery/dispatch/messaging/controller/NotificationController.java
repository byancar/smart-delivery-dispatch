package com.smartdelivery.dispatch.messaging.controller;

import com.smartdelivery.dispatch.local.service.LocalIdentity;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@Profile("demo & messaging")
@SecurityRequirement(name = "demoBearer")
public class NotificationController {
    private final LocalIdentity identity;
    private final NotificationFeed feed;

    NotificationController(LocalIdentity identity, NotificationFeed feed) {
        this.identity = identity;
        this.feed = feed;
    }

    @GetMapping(value = "/api/v1/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        identity.requireRole(identity.authenticate(auth), true);
        return feed.subscribe();
    }
}
