package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.DispatchModels.Delivery;
import com.smartdelivery.dispatch.local.model.DispatchModels.Offer;
import com.smartdelivery.dispatch.local.repository.DispatchRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("demo")
public class DispatchRounds {
    private static final int BATCH_SIZE = 16;
    private static final int RETRY_SECONDS = 5;

    private final DispatchRepository repository;
    private final LocalDispatchService dispatch;
    private final TransactionTemplate transactions;
    private final int offerSeconds;
    private final int parallelOffers;

    DispatchRounds(DispatchRepository repository, LocalDispatchService dispatch, TransactionTemplate transactions,
            @Value("${dispatch.demo.offer-seconds}") int offerSeconds,
            @Value("${dispatch.demo.parallel-offers}") int parallelOffers) {
        if (offerSeconds < 1 || offerSeconds > 300) {
            throw new IllegalArgumentException("Demo offer duration must be between 1 and 300 seconds");
        }
        if (parallelOffers < 1 || parallelOffers > 3) {
            throw new IllegalArgumentException("Demo parallel offers must be between 1 and 3");
        }
        this.repository = repository;
        this.dispatch = dispatch;
        this.transactions = transactions;
        this.offerSeconds = offerSeconds;
        this.parallelOffers = parallelOffers;
    }

    public void dispatchDueDeliveries() {
        for (int processed = 0; processed < BATCH_SIZE; processed++) {
            if (!Boolean.TRUE.equals(transactions.execute(transaction -> repository.lockNextDueDelivery()
                    .map(delivery -> {
                        dispatchLocked(delivery);
                        return true;
                    }).orElse(false)))) {
                return;
            }
        }
    }

    private void dispatchLocked(Delivery delivery) {
        UUID id = delivery.id();
        for (Offer offer : repository.expireOffers(id)) {
            Delivery updated = repository.advanceDispatchVersion(id, delivery.round());
            dispatch.event(updated, "OfferExpired", offer);
        }

        var nextDeadline = repository.earliestPendingDeadline(id, delivery.round());
        if (nextDeadline.isPresent()) {
            repository.schedule(id, nextDeadline.get());
            return;
        }

        // The delivery lock protects its offer history. The driver lock rechecks the driver
        // row, and a fresh snapshot checks assignments committed during candidate selection.
        List<UUID> candidates = repository.lockCandidates(delivery, parallelOffers).stream()
                .filter(driverId -> !repository.driverHasActiveDelivery(driverId))
                .toList();
        if (candidates.isEmpty()) {
            repository.schedule(id, repository.now().plusSeconds(RETRY_SECONDS));
            return;
        }

        int round = Math.max(delivery.round(), repository.nextOfferRound(id));
        OffsetDateTime deadline = repository.now().plusSeconds(offerSeconds);
        for (UUID driverId : candidates) {
            Offer offer = repository.insertOffer(id, driverId, round, deadline);
            Delivery updated = repository.advanceDispatchVersion(id, round);
            dispatch.event(updated, "OfferCreated", offer);
        }
        repository.schedule(id, deadline);
    }
}
