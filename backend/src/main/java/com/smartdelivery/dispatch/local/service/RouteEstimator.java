package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.DispatchModels.Point;
import com.smartdelivery.dispatch.local.model.DispatchModels.Vehicle;

public interface RouteEstimator {
    record Estimate(double distanceMeters, double durationSeconds, String source, boolean degraded) {}

    Estimate estimate(Point from, Point to, Vehicle vehicle);
}
