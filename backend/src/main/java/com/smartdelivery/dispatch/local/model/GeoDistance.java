package com.smartdelivery.dispatch.local.model;

import com.smartdelivery.dispatch.local.model.DispatchModels.Point;

/** Great-circle distance used by the local, simulated route estimator. */
public final class GeoDistance {
    private static final double EARTH_RADIUS_METERS = 6_371_000;

    private GeoDistance() {}

    public static double meters(Point from, Point to) {
        double lat1 = Math.toRadians(from.lat());
        double lat2 = Math.toRadians(to.lat());
        double deltaLat = lat2 - lat1;
        double deltaLon = Math.toRadians(to.lon() - from.lon());
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(deltaLon / 2) * Math.sin(deltaLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
