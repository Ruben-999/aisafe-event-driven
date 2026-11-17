package pt.isep.sidis.aisafe.aircraft.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Consultas de aeronaves com <b>reencaminhamento peer-to-peer</b> (enunciado, estratégia 2):
 * <ul>
 *   <li>GET de uma aeronave: procura no shard local; se não estiver, pergunta a todos os pares em paralelo e
 *       devolve a resposta de quem a tem.</li>
 *   <li>Pesquisas/listas: junta o resultado local com o de todos os pares (agregação) e ordena; a paginação é
 *       feita só depois de agregar.</li>
 *   <li>Se algum par não responder, o resultado é devolvido na mesma (disponibilidade, AP) mas marcado como
 *       parcial.</li>
 * </ul>
 */
@Service
public class AircraftQueryService {

    private static final Logger log = LoggerFactory.getLogger(AircraftQueryService.class);

    private final AircraftRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final String replicaId;

    public AircraftQueryService(AircraftRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                                ReplicaProperties replica) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.replicaId = replica.id();
    }

    /** US103 — aeronave pela matrícula, onde quer que esteja guardada. */
    public Aggregated<AircraftView> find(String registration) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        Optional<AircraftView> local = findLocal(reg);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("find aircraft " + reg, p -> peerClient.findAircraft(p, reg.value()).orElse(null));
        AircraftView chosen = null;
        for (AircraftView candidate : remote.responses().values()) {
            if (chosen == null || candidate.createdBefore(chosen)) chosen = candidate;
        }
        if (chosen == null) {
            throw new AircraftNotFoundException(reg.value(), remote.unavailable());
        }
        if (remote.responses().size() > 1) {
            log.warn("Registration {} exists in {} shards; returning the oldest (home {})",
                    reg, remote.responses().size(), chosen.homeReplica());
        }
        log.info("Aircraft {} not stored here; served by peer replica {}", reg, chosen.homeReplica());
        return new Aggregated<>(chosen, remote.unavailable(), chosen.homeReplica());
    }

    /** US104 — pesquisa em todos os shards (local ∪ pares), ordenada por matrícula. */
    public Aggregated<List<AircraftView>> search(AircraftSearchCriteria criteria) {
        Map<String, AircraftView> merged = new LinkedHashMap<>();
        searchLocal(criteria).forEach(v -> merged.put(v.registrationNumber(), v));
        var remote = fanOut.askAll("search aircraft", p -> peerClient.searchAircraft(p, criteria));
        for (List<AircraftView> peerResult : remote.responses().values()) {
            for (AircraftView v : peerResult) {
                // Matrícula duplicada em dois shards (só possível se um par estava em baixo na criação):
                // fica a mais antiga, a mesma regra em todas as réplicas.
                merged.merge(v.registrationNumber(), v, (a, b) -> a.createdBefore(b) ? a : b);
            }
        }
        List<AircraftView> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(AircraftView::registrationNumber));
        return new Aggregated<>(result, remote.unavailable(), replicaId);
    }

    // --- Só o shard local (usado pela API interna que os pares chamam) ---

    @Transactional(readOnly = true)
    public Optional<AircraftView> findLocal(RegistrationNumber reg) {
        return repository.findById(reg).map(AircraftView::of);
    }

    @Transactional(readOnly = true)
    public List<AircraftView> searchLocal(AircraftSearchCriteria criteria) {
        return repository.search(criteria).stream().map(AircraftView::of).toList();
    }
}
