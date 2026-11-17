package pt.isep.sidis.aisafe.airports.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Consultas de aeroportos com reencaminhamento peer-to-peer: shard local primeiro; se o aeroporto não estiver
 * aqui, pergunta-se a todos os pares em paralelo. Pesquisas juntam o resultado de todos os shards. Se algum par
 * não responder, a resposta é dada na mesma e marcada como parcial (AP).
 */
@Service
public class AirportQueryService {

    private static final Logger log = LoggerFactory.getLogger(AirportQueryService.class);

    private final AirportRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final String replicaId;

    public AirportQueryService(AirportRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                               ReplicaProperties replica) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.replicaId = replica.id();
    }

    /** US107 — aeroporto pelo código IATA, onde quer que esteja guardado. */
    public Aggregated<AirportView> find(String iata) {
        IataCode code = new IataCode(iata);
        Optional<AirportView> local = findLocal(code);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("find airport " + code, p -> peerClient.findAirport(p, code.value()).orElse(null));
        AirportView chosen = null;
        for (AirportView candidate : remote.responses().values()) {
            if (chosen == null || candidate.createdBefore(chosen)) chosen = candidate;
        }
        if (chosen == null) {
            throw new AirportNotFoundException(code.value(), remote.unavailable());
        }
        log.info("Airport {} not stored here; served by peer replica {}", code, chosen.homeReplica());
        return new Aggregated<>(chosen, remote.unavailable(), chosen.homeReplica());
    }

    /** US108 — pesquisa em todos os shards, ordenada por código IATA. */
    public Aggregated<List<AirportView>> search(AirportSearchCriteria criteria) {
        Map<String, AirportView> merged = new LinkedHashMap<>();
        searchLocal(criteria).forEach(v -> merged.put(v.iataCode(), v));
        var remote = fanOut.askAll("search airports", p -> peerClient.searchAirports(p, criteria));
        for (List<AirportView> peerResult : remote.responses().values()) {
            for (AirportView v : peerResult) {
                merged.merge(v.iataCode(), v, (a, b) -> a.createdBefore(b) ? a : b);
            }
        }
        List<AirportView> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(AirportView::iataCode));
        return new Aggregated<>(result, remote.unavailable(), replicaId);
    }

    @Transactional(readOnly = true)
    public Optional<AirportView> findLocal(IataCode code) {
        return repository.findById(code).map(AirportView::of);
    }

    @Transactional(readOnly = true)
    public List<AirportView> searchLocal(AirportSearchCriteria criteria) {
        return repository.search(criteria).stream().map(AirportView::of).toList();
    }
}
