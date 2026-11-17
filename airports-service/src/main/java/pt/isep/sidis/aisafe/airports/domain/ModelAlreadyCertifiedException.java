package pt.isep.sidis.aisafe.airports.domain;

public class ModelAlreadyCertifiedException extends RuntimeException {

    public ModelAlreadyCertifiedException(String manufacturer, String modelName) {
        super("Aircraft model '" + manufacturer + " " + modelName + "' is already certified for this airport.");
    }
}
