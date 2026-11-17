package pt.isep.sidis.aisafe.messaging;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Lê {@code aisafe.role} (all | command | query; por omissão all). */
abstract class RoleCondition implements Condition {

    static AisafeRole role(ConditionContext context) {
        String value = context.getEnvironment().getProperty("aisafe.role", "all");
        return AisafeRole.valueOf(value.trim().toUpperCase());
    }

    static final class CommandSide extends RoleCondition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return role(context).hasCommandSide();
        }
    }

    static final class QuerySide extends RoleCondition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return role(context).hasQuerySide();
        }
    }
}
