package pt.isep.sidis.aisafe.maintenance.infrastructure.audit;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * A propagação de utilizadores para os pares corre em background (@Async). Este decorador copia o contexto de
 * logs (MDC, onde está o X-Request-Id) para essa thread: assim o pedido de replicação leva o mesmo X-Request-Id
 * do pedido do cliente e pode ser seguido na auditoria das duas réplicas. O Spring Boot aplica-o sozinho ao
 * executor do @Async.
 */
@Component
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> {
            if (context != null) MDC.setContextMap(context);
            try {
                task.run();
            } finally {
                MDC.clear();
            }
        };
    }
}
