package pt.isep.sidis.aisafe.messaging.commands;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Onde cada instância guarda o estado dos comandos. Dados temporários, chave→valor, com prazo: no Redis desta
 * instância (Desenho §5.4). Sem Redis (instâncias só de escrita, testes) usa-se a versão em memória.
 */
public interface CommandStatusStore {

    void put(CommandStatus status);

    Optional<CommandStatus> find(String commandId);

    /** Versão em memória com prazo, para quando não há Redis. */
    final class InMemory implements CommandStatusStore {

        private record Entry(CommandStatus status, Instant expiresAt) {}

        private final Map<String, Entry> entries = new ConcurrentHashMap<>();
        private final Duration ttl;

        public InMemory(Duration ttl) {
            this.ttl = ttl;
        }

        @Override
        public void put(CommandStatus status) {
            entries.put(status.commandId(), new Entry(status, Instant.now().plus(ttl)));
        }

        @Override
        public Optional<CommandStatus> find(String commandId) {
            Entry e = entries.get(commandId);
            if (e == null) return Optional.empty();
            if (e.expiresAt().isBefore(Instant.now())) {
                entries.remove(commandId);
                return Optional.empty();
            }
            return Optional.of(e.status());
        }
    }
}
