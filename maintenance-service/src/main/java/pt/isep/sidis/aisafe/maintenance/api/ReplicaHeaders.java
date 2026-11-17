package pt.isep.sidis.aisafe.maintenance.api;

import org.springframework.http.ResponseEntity;
import pt.isep.sidis.aisafe.maintenance.application.Aggregated;

/**
 * Cabeçalhos que tornam visível, em cada resposta, o comportamento distribuído:
 * <ul>
 *   <li>{@code X-Served-By} — réplica que tinha o dado (diferente da que respondeu ⇒ houve reencaminhamento);</li>
 *   <li>{@code X-Partial-Result: true} + {@code X-Unavailable-Replicas} — algum par não respondeu, o resultado
 *       pode estar incompleto (o sistema prefere responder a falhar: AP).</li>
 * </ul>
 */
final class ReplicaHeaders {

    static final String SERVED_BY = "X-Served-By";
    static final String PROJECTION_VERSION = "X-Projection-Version";
    static final String COMMAND_ID = "X-Command-Id";
    static final String COMMAND_OWNER = "X-Command-Owner";
    static final String PARTIAL = "X-Partial-Result";
    static final String UNAVAILABLE = "X-Unavailable-Replicas";

    private ReplicaHeaders() {}

    static ResponseEntity.BodyBuilder apply(ResponseEntity.BodyBuilder builder, Aggregated<?> result) {
        if (result.servedBy() != null) {
            builder.header(SERVED_BY, result.servedBy());
        }
        builder.header(PARTIAL, Boolean.toString(result.partial()));
        if (result.partial()) {
            builder.header(UNAVAILABLE, String.join(",", result.unavailableReplicas()));
        }
        return builder;
    }
}
