package com.service.impl;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DemoGpsRouteSamplerTest {
    @Test
    void samplesAlongTheRouteDespiteUnevenVertexSpacing() {
        List<double[]> points = DemoGpsRouteSampler.sampleByDistance(List.of(
                equator(0), equator(0), equator(5), equator(10), equator(145), equator(220)
        ));

        assertEquals(6, points.size());
        assertArrayEquals(equator(0), points.get(0), 0);
        assertArrayEquals(equator(44), points.get(1), 0.00001);
        assertArrayEquals(equator(176), points.get(4), 0.00001);
        assertArrayEquals(equator(220), points.get(5), 0);
    }

    @Test
    void countsDistanceAlongBendsInsteadOfUsingEndToEndDistance() {
        List<double[]> points = DemoGpsRouteSampler.sampleByDistance(List.of(
                equator(0), equator(80), equator(0)
        ));

        assertEquals(6, points.size());
        assertArrayEquals(equator(64), points.get(2), 0.00001);
        assertArrayEquals(equator(64), points.get(3), 0.00001);
        assertArrayEquals(equator(0), points.get(5), 0);
    }

    @Test
    void increasesSegmentCountWhenFiveSegmentsWouldBeLongerThan100Km() {
        assertEquals(6, DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(40))).size());
        assertEquals(6, DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(500))).size());
        assertEquals(7, DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(500.0001))).size());
        List<double[]> points = DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(501)));
        assertEquals(7, points.size());
        assertArrayEquals(equator(501.0 / 6), points.get(1), 0.00001);
        assertArrayEquals(equator(501), points.get(6), 0);
        assertEquals(11,
                DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(1000))).size());
    }

    @Test
    void rejectsAnInvalidDistanceOrAPlanOverTheDemoPointLimit() {
        assertThrows(IllegalArgumentException.class, () ->
                DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(0))));
        assertEquals(100,
                DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(9900))).size());
        assertThrows(IllegalArgumentException.class, () ->
                DemoGpsRouteSampler.sampleByDistance(List.of(equator(0), equator(9901))));
    }

    private static double[] equator(double km) {
        return new double[]{Math.toDegrees(km / 6371.0088), 0};
    }
}
