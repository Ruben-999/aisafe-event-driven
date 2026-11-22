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
 * Liga a infraestrutura de mensagens a um serviço só por estar no classpath. O que é criado depende do papel
 * ({@code aisafe.role}): o lado de escrita tem outbox, inbox, relay e o consumidor de comandos; o lado de leitura
 * tem o estado dos comandos. Os consumidores de eventos existem sempre que houver {@link EventHandler}s.
 */
@AutoConfiguration(after = {RabbitAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
        DataRedisAutoConfiguration.class, JacksonAutoConfiguration.class, TransactionAutoConfiguration.class})
@ConditionalOnProperty(prefix = "aisafe.messaging", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(MessagingProperties.class)
public class AisafeMessagingAutoConfiguration {

    /** Publisher confirms: o relay da outbox só marca uma mensagem como publicada depois de o broker confirmar. */
    @Bean
    static BeanPostProcessor aisafePublisherConfirms() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof CachingConnectionFactory ccf) {
                    ccf.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
                }
                return bean;
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    Clock aisafeMessagingClock() {
        return Clock.systemUTC();
    }

    @Bean
    Partitioner aisafePartitioner(MessagingProperties props) {
        return new Partitioner(props.instances());
    }

    @Bean
    @ConditionalOnMissingBean
    CommandErrorMapper aisafeCommandErrorMapper() {
        return CommandErrorMapper.defaults();
    }

    /**
     * Topologia (Desenho §6.1), declarada por cada instância no arranque (idempotente):
     * exchanges; fila de eventos desta instância + retry (TTL → volta à principal) + DLQ, ligada às routing keys dos
     * handlers; e as filas de comandos de <b>todas</b> as donas do serviço (um comando para uma dona em baixo fica à
     * espera na fila dela).
     */
    @Bean
    Declarables aisafeTopology(MessagingProperties props, ObjectProvider<EventHandler> handlers) {
        List<Declarable> d = new ArrayList<>();
        TopicExchange events = ExchangeBuilder.topicExchange(MessagingNames.EVENTS_EXCHANGE).durable(true).build();
        DirectExchange commands = ExchangeBuilder.directExchange(MessagingNames.COMMANDS_EXCHANGE).durable(true).build();
        d.add(events);
        d.add(commands);

        Set<String> patterns = new LinkedHashSet<>();
        handlers.orderedStream().forEach(h -> patterns.addAll(h.routingPatterns()));
        if (!patterns.isEmpty()) {
            String main = MessagingNames.eventsQueue(props.instanceId());
            Queue eventsQueue = QueueBuilder.durable(main).quorum().build();
            Queue retry = QueueBuilder.durable(MessagingNames.retryQueue(props.instanceId())).quorum()
                    .ttl((int) props.retryDelay().toMillis())
                    .deadLetterExchange("").deadLetterRoutingKey(main)
                    .build();
            Queue dlq = QueueBuilder.durable(MessagingNames.deadLetterQueue(props.instanceId())).quorum().build();
            d.add(eventsQueue);
            d.add(retry);
            d.add(dlq);
            for (String pattern : patterns) {
                d.add(BindingBuilder.bind(eventsQueue).to(events).with(pattern));
            }
        }
        for (int owner = 1; owner <= props.instances(); owner++) {
            Queue q = QueueBuilder.durable(MessagingNames.commandsQueue(props.service(), owner)).quorum().build();
            d.add(q);
            d.add(BindingBuilder.bind(q).to(commands).with(MessagingNames.commandRoutingKey(props.service(), owner)));
        }
        return new Declarables(d);
    }

    // ---------------------------------------------------------------------------------------------- estado dos comandos

    /** Com o Redis no classpath: estado dos comandos no Redis desta instância (só no lado de leitura). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    static class RedisStatusStore {

        @Bean
        @ConditionalOnMissingBean
        CommandStatusStore aisafeCommandStatusStore(MessagingProperties props, ObjectProvider<StringRedisTemplate> redis,
                                                    ObjectMapper json, org.springframework.core.env.Environment env) {
            StringRedisTemplate template = redis.getIfAvailable();
            if (props.role().hasQuerySide() && template != null
                    && !"false".equals(env.getProperty("aisafe.messaging.redis-enabled"))) {
                return new RedisCommandStatusStore(template, json, props.commandStatusTtl());
            }
            return new CommandStatusStore.InMemory(props.commandStatusTtl());
        }
    }

    /** Sem Redis (ex. Auth, instâncias só de escrita): estado dos comandos em memória, com o mesmo prazo. */
    @Configuration(proxyBeanMethods = false)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass("org.springframework.data.redis.core.StringRedisTemplate")
    static class InMemoryStatusStore {

        @Bean
        @ConditionalOnMissingBean
        CommandStatusStore aisafeCommandStatusStore(MessagingProperties props) {
            return new CommandStatusStore.InMemory(props.commandStatusTtl());
        }
    }

    @Bean
    @ConditionalOnQuerySide
    CommandStatusProjector aisafeCommandStatusProjector(MessagingProperties props, CommandStatusStore store,
                                                        ObjectMapper json) {
        return new CommandStatusProjector(props.service(), store, json);
    }

    @Bean
    @ConditionalOnWebApplication
    @ConditionalOnClass(name = "org.springframework.web.bind.annotation.RestController")
    CommandStatusController aisafeCommandStatusController(CommandStatusStore store) {
        return new CommandStatusController(store);
    }

    @Bean
    CommandGateway aisafeCommandGateway(ConnectionFactory connectionFactory, ObjectMapper json, Partitioner partitioner,
                                        CommandStatusStore store, MessagingProperties props, Clock clock) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setReplyTimeout(props.commandTimeout().toMillis());
        template.setObservationEnabled(true);
        return new CommandGateway(template, json, partitioner, store, props, clock);
    }

    // ---------------------------------------------------------------------------------------------- consumo de eventos

    @Bean
    @ConditionalOnProperty(prefix = "aisafe.messaging", name = "listeners-enabled", matchIfMissing = true)
    SimpleMessageListenerContainer aisafeEventsContainer(ConnectionFactory connectionFactory,
                                                         ObjectProvider<EventHandler> handlers, ObjectMapper json,
                                                         RabbitTemplate rabbitTemplate, MessagingProperties props,
                                                         ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters) {
        List<EventHandler> list = handlers.orderedStream().toList();
        EventDispatcher dispatcher = new EventDispatcher(list, json, rabbitTemplate, props.instanceId(),
                props.maxAttempts(), meters.getIfAvailable());
        SimpleMessageListenerContainer container = container(connectionFactory, MessagingNames.eventsQueue(props.instanceId()));
        container.setMessageListener(dispatcher);
        container.setAutoStartup(!list.isEmpty());
        return container;
    }

    static SimpleMessageListenerContainer container(ConnectionFactory connectionFactory, String queue) {
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
        container.setQueueNames(queue);
        container.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        container.setConcurrentConsumers(1);   // ordem preservada por instância
        container.setPrefetchCount(20);
        container.setMissingQueuesFatal(false);
        container.setObservationEnabled(true); // traces através do broker (Micrometer / OpenTelemetry)
        return container;
    }

    /** Corre o relay da outbox periodicamente numa thread própria (sem exigir {@code @EnableScheduling}). */
    public static class OutboxRelayLifecycle implements SmartLifecycle {

        private final OutboxRelay relay;
        private final long intervalMillis;
        private ScheduledExecutorService executor;

        public OutboxRelayLifecycle(OutboxRelay relay, long intervalMillis) {
            this.relay = relay;
            this.intervalMillis = intervalMillis;
        }

        @Override
        public synchronized void start() {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "aisafe-outbox-relay");
                t.setDaemon(true);
                return t;
            });
            executor.scheduleWithFixedDelay(() -> {
                try {
                    relay.publishPending();
                } catch (RuntimeException e) {
                    org.slf4j.LoggerFactory.getLogger(OutboxRelay.class).warn("Outbox relay cycle failed: {}", e.toString());
                }
            }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
        }

        @Override
        public synchronized void stop() {
            if (executor != null) executor.shutdownNow();
            executor = null;
        }

        @Override
        public synchronized boolean isRunning() {
            return executor != null;
        }
    }
}
