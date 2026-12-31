package com.smartdelivery.dispatch.messaging.controller;

import com.smartdelivery.dispatch.messaging.service.MessagingService;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
@Profile("demo & messaging")
public class NotificationFeed {
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);
    private final MessagingService messaging;
    private final TaskScheduler scheduler;
    private final Semaphore connections = new Semaphore(32);

    NotificationFeed(MessagingService messaging, @Qualifier("notificationScheduler") TaskScheduler scheduler) {
        this.messaging = messaging;
        this.scheduler = scheduler;
    }

    public SseEmitter subscribe() {
        long position = messaging.position();
        if (!connections.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event stream capacity reached");
        }
        var emitter = new SseEmitter(Duration.ofMinutes(30).toMillis());
        var open = new AtomicBoolean(true);
        var task = new AtomicReference<ScheduledFuture<?>>();
        Runnable close = () -> {
            if (open.getAndSet(false)) {
                ScheduledFuture<?> future = task.get();
                if (future != null) {
                    future.cancel(false);
                }
                connections.release();
            }
        };
        emitter.onCompletion(close);
        emitter.onTimeout(close);
        emitter.onError(ignored -> close.run());
        Runnable poll = new Runnable() {
            private long cursor = position;
            private long lastHeartbeat;

            @Override
            public void run() {
                if (!open.get()) {
                    return;
                }
                try {
                    long now = System.nanoTime();
                    if (lastHeartbeat == 0) {
                        emitter.send(SseEmitter.event().name("ready").data("{}"));
                        lastHeartbeat = now;
                    } else if (now - lastHeartbeat >= HEARTBEAT.toNanos()) {
                        emitter.send(SseEmitter.event().comment("heartbeat"));
                        lastHeartbeat = now;
                    }
                    for (var notification : messaging.after(cursor)) {
                        emitter.send(SseEmitter.event().name("delivery-changed")
                                .id(notification.eventId().toString()).data(notification));
                        cursor = notification.position();
                    }
                } catch (IOException | RuntimeException failure) {
                    close.run();
                    emitter.completeWithError(failure);
                }
            }
        };
        try {
            ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(poll, Duration.ofMillis(500));
            task.set(future);
            if (!open.get()) {
                future.cancel(false);
            }
        } catch (RuntimeException failure) {
            close.run();
            throw failure;
        }
        return emitter;
    }
}
