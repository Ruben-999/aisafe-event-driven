package pt.isep.sidis.aisafe.airports.application;

import pt.isep.sidis.aisafe.airports.application.AirportView.ContactView;
import pt.isep.sidis.aisafe.airports.application.AirportView.HoursView;
import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportContact;
import pt.isep.sidis.aisafe.airports.domain.AirportState;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.ModelCertification;
import pt.isep.sidis.aisafe.airports.domain.OperatingHours;
import pt.isep.sidis.aisafe.airports.domain.Photo;

import java.time.Instant;
import java.util.List;

/**
 * Uma alteração a um aeroporto, em forma de dados (padrão Command). Assim qualquer escrita — estado,
 * certificação, instalação, foto, horário/contactos — é reencaminhada da mesma maneira para a réplica dona
 * ({@code POST /internal/airports/{iata}/commands}), que a aplica com {@link #applyTo}.
 */
public record AirportCommand(Type type, String state, String manufacturer, String modelName, String facilityType,
                             String identifier, String description, String url, String caption,
                             HoursView operatingHours, List<ContactView> contacts) {

    public enum Type { CHANGE_STATUS, CERTIFY_MODEL, ADD_FACILITY, ADD_PHOTO, UPDATE_DETAILS }

    public static AirportCommand changeStatus(String state) {
        return new AirportCommand(Type.CHANGE_STATUS, state, null, null, null, null, null, null, null, null, null);
    }

    public static AirportCommand certify(String manufacturer, String modelName) {
        return new AirportCommand(Type.CERTIFY_MODEL, null, manufacturer, modelName, null, null, null, null, null, null, null);
    }

    public static AirportCommand addFacility(String type, String identifier, String description) {
        return new AirportCommand(Type.ADD_FACILITY, null, null, null, type, identifier, description, null, null, null, null);
    }

    public static AirportCommand addPhoto(String url, String caption) {
        return new AirportCommand(Type.ADD_PHOTO, null, null, null, null, null, null, url, caption, null, null);
    }

    public static AirportCommand updateDetails(HoursView hours, List<ContactView> contacts) {
        return new AirportCommand(Type.UPDATE_DETAILS, null, null, null, null, null, null, null, null, hours, contacts);
    }

    /**
     * Valida o comando sem tocar em nenhum aeroporto (400 antes de qualquer pedido na rede), construindo os
     * value objects que vão ser usados.
     */
    public void validate() {
        if (type == null) throw new IllegalArgumentException("Command type is required.");
        switch (type) {
            case CHANGE_STATUS -> AirportState.parse(state);
            case CERTIFY_MODEL -> new ModelCertification(manufacturer, modelName);
            case ADD_FACILITY -> new Facility(facilityType, identifier, description);
            case ADD_PHOTO -> new Photo(url, caption);
            case UPDATE_DETAILS -> {
                if (operatingHours == null && contacts == null) {
                    throw new IllegalArgumentException("At least one of operatingHours or contacts must be supplied.");
                }
                hours();
                contactList();
            }
        }
    }

    /** Aplica o comando ao agregado (as invariantes são verificadas pelo próprio Airport). */
    public void applyTo(Airport airport, Instant now) {
        switch (type) {
            case CHANGE_STATUS -> airport.changeStatus(AirportState.parse(state), now);
            case CERTIFY_MODEL -> airport.certify(new ModelCertification(manufacturer, modelName), now);
            case ADD_FACILITY -> airport.addFacility(new Facility(facilityType, identifier, description), now);
            case ADD_PHOTO -> airport.addPhoto(new Photo(url, caption), now);
            case UPDATE_DETAILS -> airport.updateDetails(hours(), contactList(), now);
        }
    }

    private OperatingHours hours() {
        return operatingHours == null ? null
                : new OperatingHours(operatingHours.operates24Hours(), operatingHours.opens(), operatingHours.closes());
    }

    private List<AirportContact> contactList() {
        return contacts == null ? null
                : contacts.stream().map(c -> new AirportContact(c.type(), c.value(), c.description())).toList();
    }
}
