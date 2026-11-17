package pt.isep.sidis.aisafe.airports.domain;

/** Critérios da pesquisa de aeroportos (US108). Campos nulos = sem filtro; procura "contém". */
public record AirportSearchCriteria(String name, String city, String country) {

    public AirportSearchCriteria {
        name = blankToNull(name);
        city = blankToNull(city);
        country = blankToNull(country);
    }

    public static AirportSearchCriteria all() {
        return new AirportSearchCriteria(null, null, null);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
