package pt.isep.sidis.aisafe.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Configuração da infraestrutura de mensagens (prefixo {@code aisafe.messaging}).
 *
 * @param service            nome curto do serviço, usado nas routing keys e nas filas (ex. {@code aircraft})
 * @param instanceId         identidade desta instância (ex. {@code aircraft-r1}); por omissão {@code aisafe.instance.id}
 * @param instanceIndex      número desta instância de escrita (1..instances): define de que agregados é dona
 * @param instances          número de instâncias de escrita do serviço (fixo: 2)
 * @param role               papel no CQRS
 * @param listenersEnabled   liga os consumidores (eventos e comandos); desligar nos testes sem broker
 * @param relayEnabled       liga o relay da outbox; desligar nos testes sem broker
 * @param outboxPollInterval intervalo do relay da outbox
 * @param commandTimeout     quanto tempo um pedido HTTP espera pela resposta da dona antes de devolver 202
 * @param retryDelay         atraso antes de voltar a tentar um evento que falhou
 * @param maxAttempts        tentativas por evento antes de ir para a DLQ
 * @param commandStatusTtl   tempo durante o qual o estado de um comando fica disponível
 */
@ConfigurationProperties(prefix = "aisafe.messaging")
public record MessagingProperties(String service, String instanceId, Integer instanceIndex, Integer instances,
                                  AisafeRole role, Boolean listenersEnabled, Boolean relayEnabled,
                                  Duration outboxPollInterval, Duration commandTimeout, Duration retryDelay,
                                  Integer maxAttempts, Duration commandStatusTtl) {

    public MessagingProperties {
        if (service == null || service.isBlank()) {
            throw new IllegalArgumentException("aisafe.messaging.service must be configured (e.g. 'aircraft').");
        }
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("aisafe.messaging.instance-id (or aisafe.instance.id) must be configured.");
        }
        if (instances == null) instances = 2;
        if (instanceIndex == null) instanceIndex = 1;
        if (instanceIndex < 1 || instanceIndex > instances) {
            throw new IllegalArgumentException("aisafe.messaging.instance-index must be between 1 and " + instances + ".");
        }
        if (role == null) role = AisafeRole.ALL;
        if (listenersEnabled == null) listenersEnabled = true;
        if (relayEnabled == null) relayEnabled = true;
        if (outboxPollInterval == null) outboxPollInterval = Duration.ofMillis(200);
        if (commandTimeout == null) commandTimeout = Duration.ofSeconds(2);
        if (retryDelay == null) retryDelay = Duration.ofSeconds(5);
        if (maxAttempts == null) maxAttempts = 3;
        if (commandStatusTtl == null) commandStatusTtl = Duration.ofMinutes(15);
    }
}
