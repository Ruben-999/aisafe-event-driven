package pt.isep.sidis.aisafe.messaging.autoconfigure;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.CommandDispatcher;
import pt.isep.sidis.aisafe.messaging.commands.CommandErrorMapper;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import pt.isep.sidis.aisafe.messaging.commands.CommandHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandStatusController;
import pt.isep.sidis.aisafe.messaging.commands.CommandStatusProjector;
import pt.isep.sidis.aisafe.messaging.commands.CommandStatusStore;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.commands.RedisCommandStatusStore;
import pt.isep.sidis.aisafe.messaging.events.EventDispatcher;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;
import pt.isep.sidis.aisafe.messaging.outbox.MessagingSchema;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import pt.isep.sidis.aisafe.messaging.outbox.OutboxRelay;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Lado de escrita (Desenho §6.3): outbox, inbox, publicação de eventos, relay e consumidor de comandos. Só existe nas
 * instâncias com lado de escrita e com BD relacional (no modo {@code query} não há PostgreSQL).
 */
@AutoConfiguration(after = {AisafeMessagingAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
        TransactionAutoConfiguration.class})
@ConditionalOnProperty(prefix = "aisafe.messaging", name = "enabled", matchIfMissing = true)
@ConditionalOnCommandSide
@ConditionalOnBean(JdbcTemplate.class)
public class AisafeCommandSideAutoConfiguration {


    @Bean
    MessagingSchema aisafeMessagingSchema(JdbcTemplate jdbc) {
        return new MessagingSchema(jdbc);
    }

    @Bean
    Outbox aisafeOutbox(JdbcTemplate jdbc, Clock clock, MessagingSchema schema) {
        return new Outbox(jdbc, clock);
    }

    @Bean
    Inbox aisafeInbox(JdbcTemplate jdbc, Clock clock, MessagingSchema schema) {
        return new Inbox(jdbc, clock);
    }

    @Bean
    EventPublisher aisafeEventPublisher(Outbox outbox, ObjectMapper json, Clock clock,
                                        MessagingProperties props,
                                        ObjectProvider<io.micrometer.tracing.Tracer> tracer,
                                        ObjectProvider<io.micrometer.tracing.propagation.Propagator> propagator) {
        return new EventPublisher(outbox, json, clock, props.instanceId(),
                tracer.getIfAvailable(), propagator.getIfAvailable());
    }

    @Bean
    OutboxRelay aisafeOutboxRelay(Outbox outbox, RabbitTemplate rabbitTemplate,
                                  ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters) {
        io.micrometer.core.instrument.MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            io.micrometer.core.instrument.Gauge.builder("aisafe.outbox.pending", outbox, Outbox::countPending)
                    .description("Number of unpublished domain events waiting in the transactional outbox")
                    .register(registry);
        }
        return new OutboxRelay(outbox, rabbitTemplate, java.time.Duration.ofSeconds(5), registry);
    }


    @Bean
    @ConditionalOnProperty(prefix = "aisafe.messaging", name = "listeners-enabled", matchIfMissing = true)
    SimpleMessageListenerContainer aisafeCommandsContainer(ConnectionFactory connectionFactory,
                                                           ObjectProvider<CommandHandler<?>> handlers,
                                                           ObjectMapper json, RabbitTemplate rabbitTemplate,
                                                           PlatformTransactionManager transactionManager,
                                                           Inbox inbox, EventPublisher events,
                                                           CommandErrorMapper errors, MessagingProperties props) {
        List<CommandHandler<?>> list = handlers.orderedStream().toList();
        CommandDispatcher dispatcher = new CommandDispatcher(list, json, rabbitTemplate,
                new TransactionTemplate(transactionManager), inbox, events, errors, props.service());
        SimpleMessageListenerContainer container = AisafeMessagingAutoConfiguration.container(connectionFactory,
                MessagingNames.commandsQueue(props.service(), props.instanceIndex()));
        container.setMessageListener(dispatcher);
        container.setAutoStartup(!list.isEmpty());
        return container;
    }

    @Bean
    @ConditionalOnProperty(prefix = "aisafe.messaging", name = "relay-enabled", matchIfMissing = true)
    AisafeMessagingAutoConfiguration.OutboxRelayLifecycle aisafeOutboxRelayLifecycle(OutboxRelay relay, MessagingProperties props) {
        return new AisafeMessagingAutoConfiguration.OutboxRelayLifecycle(relay, props.outboxPollInterval().toMillis());
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
    @org.springframework.boot.autoconfigure.condition.ConditionalOnClass(name = "org.springframework.web.bind.annotation.RestController")
    pt.isep.sidis.aisafe.messaging.outbox.OutboxReplayController aisafeOutboxReplayController(Outbox outbox, OutboxRelay relay) {
        return new pt.isep.sidis.aisafe.messaging.outbox.OutboxReplayController(outbox, relay);
    }
}
