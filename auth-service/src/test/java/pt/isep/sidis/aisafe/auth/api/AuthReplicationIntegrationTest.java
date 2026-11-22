package pt.isep.sidis.aisafe.auth.api;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import pt.isep.sidis.aisafe.auth.application.UserEventPayload;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtTokenProvider;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Replicação assíncrona do Auth de ponta a ponta contra RabbitMQ e PostgreSQL reais (Testcontainers):
 * outbox relay → {@code aisafe.events} ({@code auth.user.changed}) → consumidor LWW + replay da outbox.
 */
@Testcontainers
@SpringBootTest(properties = {
        "aisafe.instance.id=auth-r1",
        "aisafe.messaging.instance-id=auth-r1",
        "aisafe.messaging.listeners-enabled=true",
        "aisafe.messaging.relay-enabled=true",
        "aisafe.messaging.outbox-poll-interval=100ms"
})
@AutoConfigureMockMvc
class AuthReplicationIntegrationTest {

    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.1-management");
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokenProvider;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitAdmin admin;
    @Autowired ObjectMapper json;

    private String adminBearer() {
        return "Bearer " + tokenProvider.generate("admin", "ADMIN").token();
    }

    @Test
    void creatingUserPublishesAuthUserChangedToRabbitMq() throws Exception {
        AnonymousQueue spy = new AnonymousQueue();
        admin.declareQueue(spy);
        admin.declareBinding(BindingBuilder.bind(spy)
                .to(new TopicExchange(MessagingNames.EVENTS_EXCHANGE))
                .with(UserEventPayload.EVENT_USER_CHANGED));

        mvc.perform(post("/api/v1/auth/users")
                        .header("Authorization", adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"rabbit.user\",\"password\":\"secret123\",\"role\":\"ATCC\"}"))
                .andExpect(status().isCreated());

        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        EventEnvelope received = null;
        while (Instant.now().isBefore(deadline)) {
            Message msg = rabbitTemplate.receive(spy.getName(), 500);
            if (msg != null) {
                EventEnvelope env = json.readValue(msg.getBody(), EventEnvelope.class);
                if ("rabbit.user".equals(env.aggregateId())) {
                    received = env;
                    break;
                }
            }
        }
        assertThat(received).isNotNull();
        assertThat(received.eventType()).isEqualTo("auth.user.changed");
        assertThat(received.producer()).isEqualTo("auth-r1");
        UserEventPayload payload = json.treeToValue(received.payload(), UserEventPayload.class);
        assertThat(payload.username()).isEqualTo("rabbit.user");
        assertThat(payload.role()).isEqualTo("ATCC");
        assertThat(payload.enabled()).isTrue();
        assertThat(payload.originInstance()).isEqualTo("auth-r1");
    }

    @Test
    void consumesRemoteAuthUserChangedFromBrokerAndAllowsLogin() throws Exception {
        String hash = new BCryptPasswordEncoder(4).encode("peerpass123");
        Instant now = Instant.now();
        EventEnvelope remoteEvent = new EventEnvelope(
                UUID.randomUUID().toString(), UserEventPayload.EVENT_USER_CHANGED, 1, "peer.pilot", 0, now,
                "auth-r2", UUID.randomUUID().toString(), null,
                json.valueToTree(new UserEventPayload("peer.pilot", hash, "ATCC", true, now, "auth-r2")));

        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, UserEventPayload.EVENT_USER_CHANGED,
                MessageBuilder.withBody(json.writeValueAsBytes(remoteEvent))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .build());

        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            int status = mvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"peer.pilot\",\"password\":\"peerpass123\"}"))
                    .andReturn().getResponse().getStatus();
            if (status == 200) break;
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("User 'peer.pilot' was never replicated via RabbitMQ");
            }
            Thread.sleep(150);
        }

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"peer.pilot\",\"password\":\"peerpass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ATCC"));
    }
}
