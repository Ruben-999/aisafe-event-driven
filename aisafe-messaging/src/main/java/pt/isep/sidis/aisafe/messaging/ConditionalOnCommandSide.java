package pt.isep.sidis.aisafe.messaging;

import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** O bean só existe nas instâncias com lado de escrita ({@code aisafe.role} = all ou command). */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(RoleCondition.CommandSide.class)
public @interface ConditionalOnCommandSide {
}
