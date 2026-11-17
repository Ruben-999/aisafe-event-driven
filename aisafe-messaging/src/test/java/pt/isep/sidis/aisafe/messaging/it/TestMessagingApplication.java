package pt.isep.sidis.aisafe.messaging.it;

import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Mini serviço de teste: um "agregado" Thing numa tabela, um comando para o criar e dois consumidores de eventos. */
@SpringBootApplication
public class TestMessagingApplication {

    public record CreateThing(String id, String name) {}

    /** Recebe todos os eventos test.thing.* (como uma projeção faria). */
    public static class RecordingHandler implements EventHandler {
        public final List<EventEnvelope> received = new CopyOnWriteArrayList<>();

        @Override
        public List<String> routingPatterns() {
            return List.of("test.thing.*");
        }

        @Override
        public void handle(EventEnvelope event) {
            received.add(event);
        }
    }

    /** Falha sempre: para testar retry com atraso e DLQ. */
    public static class PoisonHandler implements EventHandler {
        public final AtomicInteger attempts = new AtomicInteger();

        @Override
        public List<String> routingPatterns() {
            return List.of("test.poison.*");
        }

        @Override
        public void handle(EventEnvelope event) {
            attempts.incrementAndGet();
            throw new IllegalStateException("poison");
        }
    }

    @Bean
    RecordingHandler recordingHandler() {
        return new RecordingHandler();
    }

    @Bean
    PoisonHandler poisonHandler() {
        return new PoisonHandler();
    }

    @Bean
    CommandHandler<CreateThing> createThingHandler(JdbcTemplate jdbc, EventPublisher events) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS things (id VARCHAR(50) PRIMARY KEY, name VARCHAR(100) NOT NULL)");
        return new CommandHandler<>() {
            @Override
            public String commandType() {
                return "test.create";
            }

            @Override
            public Class<CreateThing> payloadType() {
                return CreateThing.class;
            }

            @Override
            public CommandResult handle(CreateThing payload, CommandMessage command) {
                if (payload.name() == null || payload.name().isBlank()) {
                    throw new IllegalArgumentException("name is required");
                }
                Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM things WHERE id = ?", Integer.class, payload.id());
                if (exists != null && exists > 0) {
                    throw new IllegalStateException("thing " + payload.id() + " already exists");
                }
                jdbc.update("INSERT INTO things (id, name) VALUES (?, ?)", payload.id(), payload.name());
                events.publish("test.thing.created", payload.id(), 1, payload);
                return CommandResult.created(payload.id(), payload);
            }
        };
    }
}
