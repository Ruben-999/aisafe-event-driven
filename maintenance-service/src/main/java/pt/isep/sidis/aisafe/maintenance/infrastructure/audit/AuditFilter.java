package pt.isep.sidis.aisafe.maintenance.infrastructure.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.stream.Collectors;

/**
 * Registo de auditoria (enunciado: "access control and audit logging"): uma linha por pedido à API com
 * quem (utilizador ou serviço e papel), o quê (método + recurso), onde (réplica), resultado (código HTTP)
 * e duração. Inclui os pedidos recusados (401/403). Vai para o logger AUDIT, que o logback escreve num
 * ficheiro próprio por réplica (logs/audit-&lt;réplica&gt;.log).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AuditFilter extends OncePerRequestFilter {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    private final String replicaId;

    public AuditFilter(@Value("${aisafe.instance.id}") String replicaId) {
        this.replicaId = replicaId;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !(uri.startsWith("/api/") || uri.startsWith("/internal/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            // Este filtro envolve a cadeia de segurança, que já limpou o SecurityContext: o autenticado é lido
            // do atributo que o AuditPrincipalCapture deixou no pedido.
            Object who = request.getAttribute(AuditPrincipalCapture.ATTRIBUTE);
            long ms = (System.nanoTime() - start) / 1_000_000;
            String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
            AUDIT.info("replica={} principal={} method={} resource={}{} status={} durationMs={}",
                    replicaId, who == null ? "anonymous" : who, request.getMethod(), request.getRequestURI(), query,
                    response.getStatus(), ms);
        }
    }

    /** Descrição do autenticado: "nome[PAPEL]". */
    static String describe(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) return null;
        String roles = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a).collect(Collectors.joining(","));
        return auth.getName() + "[" + roles + "]";
    }

    static void capture(HttpServletRequest request) {
        String who = describe(SecurityContextHolder.getContext().getAuthentication());
        if (who != null) request.setAttribute(AuditPrincipalCapture.ATTRIBUTE, who);
    }
}
