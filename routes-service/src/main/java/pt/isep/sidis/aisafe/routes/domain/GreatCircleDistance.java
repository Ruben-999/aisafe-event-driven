package pt.isep.sidis.aisafe.routes.domain;

/**
 * Domain service — distância ortodrómica entre dois pontos (fórmula de Haversine), igual à do monólito.
 * A distância de uma rota é calculada uma vez, na criação, com as coordenadas pedidas ao componente Airports.
 */
public final class GreatCircleDistance {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private GreatCircleDistance() {}

    public static double km(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.pow(Math.sin(dLon / 2), 2) * Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2));
        double km = 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(a));
        return Math.round(km * 10.0) / 10.0; // precisão de 0,1 km
    }
}
