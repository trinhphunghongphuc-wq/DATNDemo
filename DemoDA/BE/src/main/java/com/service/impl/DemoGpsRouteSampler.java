package com.service.impl;

import java.util.ArrayList;
import java.util.List;

final class DemoGpsRouteSampler {
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final double MAX_SEGMENT_KM = 100;
    private static final double DISTANCE_ROUNDING_TOLERANCE_KM = 1e-9;
    private static final int MIN_SEGMENTS = 5;
    private static final int MAX_POINTS = 100;

    private DemoGpsRouteSampler() {
    }

    // Route coordinates follow GeoJSON order: longitude, latitude.
    static List<double[]> sampleByDistance(List<double[]> route) {
        double[] cumulativeKm = new double[route.size()];
        int last = route.size() - 1;
        for (int index = 1; index <= last; index++) {
            cumulativeKm[index] = cumulativeKm[index - 1]
                    + distanceKm(route.get(index - 1), route.get(index));
        }

        double routeKm = cumulativeKm[last];
        if (!Double.isFinite(routeKm) || routeKm <= 0) {
            throw new IllegalArgumentException("Chiều dài tuyến demo phải lớn hơn 0 km");
        }
        // Ignore floating-point noise at exact multiples of MAX_SEGMENT_KM.
        int segmentsByDistance = (int) Math.ceil(
                (routeKm - DISTANCE_ROUNDING_TOLERANCE_KM) / MAX_SEGMENT_KM
        );
        int segmentCount = Math.max(MIN_SEGMENTS, segmentsByDistance);
        if (segmentCount >= MAX_POINTS) {
            throw new IllegalArgumentException("Tuyến đường vượt giới hạn 100 điểm demo");
        }

        List<double[]> positions = new ArrayList<>(segmentCount + 1);
        positions.add(route.get(0));
        int routeSegmentEnd = 1;
        for (int sample = 1; sample < segmentCount; sample++) {
            double targetKm = routeKm * sample / segmentCount;
            while (cumulativeKm[routeSegmentEnd] < targetKm) {
                routeSegmentEnd++;
            }
            double segmentStartKm = cumulativeKm[routeSegmentEnd - 1];
            double fraction = (targetKm - segmentStartKm)
                    / (cumulativeKm[routeSegmentEnd] - segmentStartKm);
            double[] start = route.get(routeSegmentEnd - 1);
            double[] end = route.get(routeSegmentEnd);
            positions.add(new double[]{
                    start[0] + fraction * (end[0] - start[0]),
                    start[1] + fraction * (end[1] - start[1])
            });
        }
        positions.add(route.get(last));
        return positions;
    }

    private static double distanceKm(double[] start, double[] end) {
        double startLatitude = Math.toRadians(start[1]);
        double endLatitude = Math.toRadians(end[1]);
        double sinHalfLatitude = Math.sin((endLatitude - startLatitude) / 2);
        double sinHalfLongitude = Math.sin(Math.toRadians(end[0] - start[0]) / 2);
        double a = sinHalfLatitude * sinHalfLatitude + Math.cos(startLatitude) * Math.cos(endLatitude)
                * sinHalfLongitude * sinHalfLongitude;
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(Math.min(1, a)));
    }
}
