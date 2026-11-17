package pt.isep.sidis.aisafe.maintenance.infrastructure.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Corre dentro da cadeia do Spring Security, logo depois da autenticação, e guarda no pedido quem é o
 * autenticado. O AuditFilter (que envolve toda a cadeia) lê-o no fim, quando o SecurityContext já foi limpo.
 */
public class AuditPrincipalCapture extends OncePerRequestFilter {

    public static final String ATTRIBUTE = "aisafe.audit.principal";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AuditFilter.capture(request);
        chain.doFilter(request, response);
    }
}
