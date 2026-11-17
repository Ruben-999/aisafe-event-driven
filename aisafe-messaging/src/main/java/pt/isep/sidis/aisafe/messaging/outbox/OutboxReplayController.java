package pt.isep.sidis.aisafe.messaging.outbox;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.messaging.MessagingNames;

import java.util.Map;

/**
 * {@code POST /api/v1/admin/events/replay} — volta a publicar todos os eventos que esta instância produziu (Desenho
 * §5.5). A outbox não se apaga depois de publicada e funciona como <b>registo de eventos</b> da dona: serve para
 * reconstruir projeções e cópias locais de instâncias que só começaram a ouvir depois (fila criada mais tarde) ou que
 * perderam a BD de leitura. Seguro porque todos os consumidores são idempotentes (versão do agregado ou inbox).
 * O serviço tem de autorizar este caminho (papel ADMIN) na sua {@code SecurityConfig}.
 */
@RestController
public class OutboxReplayController {

    private final Outbox outbox;
    private final OutboxRelay relay;

    public OutboxReplayController(Outbox outbox, OutboxRelay relay) {
        this.outbox = outbox;
        this.relay = relay;
    }

    @PostMapping("/api/v1/admin/events/replay")
    public ResponseEntity<Map<String, Object>> replay() {
        var events = outbox.history(MessagingNames.EVENTS_EXCHANGE);
        int republished = 0;
        for (Outbox.Entry e : events) {
            if (relay.republish(e)) republished++;
        }
        return ResponseEntity.ok(Map.of("events", events.size(), "republished", republished));
    }
}
