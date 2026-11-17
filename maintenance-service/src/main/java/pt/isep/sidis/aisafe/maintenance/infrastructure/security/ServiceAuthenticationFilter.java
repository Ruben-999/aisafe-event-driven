package pt.isep.sidis.aisafe.maintenance.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.security.auth.x500.X500Principal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.List;

/**
 * Autenticação serviço-a-serviço (réplicas pares e outros componentes). Um pedido fica autenticado com o
 * papel SERVICE se trouxer:
 * <ol>
 *   <li><b>um certificado de cliente válido</b> (mTLS — decisão do grupo de 2026-10-06): o TLS já verificou
 *       a cadeia contra a truststore (CA do projeto); aqui só se exige que o CN comece por "aisafe-"; ou</li>
 *   <li><b>a chave de serviço</b> no cabeçalho {@value #HEADER} (modo de desenvolvimento sem TLS, igual ao Auth).</li>
 * </ol>
 * Com {@code aisafe.security.require-client-cert=true} a chave deixa de ser aceite e só o mTLS conta.
 */
public class ServiceAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Service-Key";
    public static final String SERVICE_ROLE = "SERVICE";
    private static final String CERT_ATTRIBUTE = "jakarta.servlet.request.X509Certificate";

    private final byte[] expectedKey;
    private final boolean requireClientCert;

    public ServiceAuthenticationFilter(String serviceKey, boolean requireClientCert) {
        if (!requireClientCert && (serviceKey == null || serviceKey.isBlank())) {
            throw new IllegalArgumentException("aisafe.replica.service-key must be configured.");
        }
        this.expectedKey = serviceKey == null ? new byte[0] : serviceKey.getBytes(StandardCharsets.UTF_8);
        this.requireClientCert = requireClientCert;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String serviceName = serviceFromCertificate(request);
        if (serviceName == null && !requireClientCert) {
            serviceName = serviceFromKey(request);
        }
        if (serviceName != null) {
            var authentication = new UsernamePasswordAuthenticationToken(
                    serviceName, null, List.of(new SimpleGrantedAuthority("ROLE_" + SERVICE_ROLE)));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        chain.doFilter(request, response);
    }

    private static String serviceFromCertificate(HttpServletRequest request) {
        if (!(request.getAttribute(CERT_ATTRIBUTE) instanceof X509Certificate[] chain) || chain.length == 0) {
            return null;
        }
        String cn = commonName(chain[0].getSubjectX500Principal());
        return cn != null && cn.startsWith("aisafe-") ? cn : null;
    }

    private String serviceFromKey(HttpServletRequest request) {
        String provided = request.getHeader(HEADER);
        // Comparação em tempo constante, para não revelar a chave por medição de tempos.
        if (provided != null && MessageDigest.isEqual(expectedKey, provided.getBytes(StandardCharsets.UTF_8))) {
            return "service-key";
        }
        return null;
    }

    static String commonName(X500Principal principal) {
        for (String part : principal.getName(X500Principal.RFC2253).split(",")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("CN=")) {
                return trimmed.substring(3);
            }
        }
        return null;
    }
}
