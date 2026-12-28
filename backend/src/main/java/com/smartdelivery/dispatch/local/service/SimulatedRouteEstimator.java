package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.model.DispatchModels.Vehicle;
import com.smartdelivery.dispatch.local.model.GeoDistance;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Deterministic local estimator: Haversine distance and a configurable average
 * speed per vehicle. No external routing provider is called in Stage 3.
 */
@Service
@Profile("demo")
public class SimulatedRouteEstimator implements RouteEstimator {
    public static final String SOURCE = "SIMULATED_HAVERSINE";
    private final Map<Vehicle, Double> metersPerSecond = new EnumMap<>(Vehicle.class);

    public SimulatedRouteEstimator(
            @Value("${dispatch.route.speed-kmh.bicycle}") double bicycleKmh,
            @Value("${dispatch.route.speed-kmh.motorcycle}") double motorcycleKmh,
            @Value("${dispatch.route.speed-kmh.car}") double carKmh) {
        putSpeed(Vehicle.BICYCLE, bicycleKmh);
        putSpeed(Vehicle.MOTORCYCLE, motorcycleKmh);
        putSpeed(Vehicle.CAR, carKmh);
    }

    private void putSpeed(Vehicle vehicle, double kmh) {
        if (!Double.isFinite(kmh) || kmh <= 0) {
            throw new IllegalArgumentException("Simulated route speeds must be positive");
        }
        metersPerSecond.put(vehicle, kmh / 3.6);
    }

    @Override
    public Estimate estimate(Point from, Point to, Vehicle vehicle) {
        double distance = GeoDistance.meters(from, to);
        double speed = metersPerSecond.get(vehicle);
        return new Estimate(distance, distance / speed, SOURCE, false);
    }
}
