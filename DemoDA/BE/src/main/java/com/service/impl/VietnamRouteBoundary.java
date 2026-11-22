package com.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBReader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.zip.GZIPInputStream;

@Component
final class VietnamRouteBoundary {
    private final GeometryFactory geometries = new GeometryFactory();
    private final PreparedGeometry boundary;

    VietnamRouteBoundary() {
        try (var data = VietnamRouteBoundary.class.getResourceAsStream("/routing/vietnam-osm-49915.wkb.gz")) {
            if (data == null) {
                throw new IllegalStateException("Missing Vietnam routing boundary resource");
            }
            try (var input = new GZIPInputStream(data)) {
                Geometry country = new WKBReader(geometries).read(input.readAllBytes());
                if (!(country instanceof Polygonal) || country.isEmpty() || !country.isValid()) {
                    throw new IllegalStateException("Invalid Vietnam routing boundary geometry");
                }
                boundary = PreparedGeometryFactory.prepare(country);
            }
        } catch (IOException | ParseException exception) {
            throw new IllegalStateException("Cannot load the Vietnam routing boundary", exception);
        }
    }

    boolean coversPoint(double longitude, double latitude) {
        return boundary.covers(geometries.createPoint(new Coordinate(longitude, latitude)));
    }

    boolean coversRoute(JsonNode coordinates) {
        Coordinate[] line = new Coordinate[coordinates.size()];
        for (int index = 0; index < line.length; index++) {
            JsonNode point = coordinates.path(index);
            if (!point.isArray() || !point.path(0).isNumber() || !point.path(1).isNumber()) {
                return false;
            }
            double longitude = point.path(0).doubleValue();
            double latitude = point.path(1).doubleValue();
            if (!Double.isFinite(longitude) || !Double.isFinite(latitude)) {
                return false;
            }
            line[index] = new Coordinate(longitude, latitude);
        }
        return line.length >= 2 && boundary.covers(geometries.createLineString(line));
    }
}
