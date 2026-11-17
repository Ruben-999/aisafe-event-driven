package pt.isep.sidis.aisafe.airports.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.airports.application.AirportCommand;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService;
import pt.isep.sidis.aisafe.airports.application.AirportQueryService;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.IataCode;

import java.util.List;

/**
 * API interna, usada só entre réplicas do Airports (papel SERVICE: mTLS ou chave de serviço).
 * Responde <b>apenas com os dados deste shard</b> e nunca reencaminha — não há ciclos.
 */
@Hidden
@RestController
@RequestMapping("/internal/airports")
public class InternalPeerController {

    private final AirportQueryService queries;
    private final AirportCommandService commands;

    public InternalPeerController(AirportQueryService queries, AirportCommandService commands) {
        this.queries = queries;
        this.commands = commands;
    }

    @GetMapping("/{iataCode}")
    public ResponseEntity<AirportView> local(@PathVariable String iataCode) {
        return ResponseEntity.of(queries.findLocal(new IataCode(iataCode)));
    }

    @GetMapping
    public List<AirportView> localSearch(@RequestParam(required = false) String name,
                                         @RequestParam(required = false) String city,
                                         @RequestParam(required = false) String country) {
        return queries.searchLocal(new AirportSearchCriteria(name, city, country));
    }

    /** Comando reencaminhado por um par: aplica-se só se o aeroporto estiver neste shard (404 caso contrário). */
    @PostMapping("/{iataCode}/commands")
    public ResponseEntity<AirportView> execute(@PathVariable String iataCode, @RequestBody AirportCommand command) {
        command.validate();
        return ResponseEntity.of(commands.executeLocally(new IataCode(iataCode), command));
    }
}
