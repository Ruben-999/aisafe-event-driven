package pt.isep.sidis.aisafe.auth.infrastructure.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.security.auth.x500.X500Principal;
import java.security.cert.X509Certificate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Autenticação serviço-a-serviço: certificado de cliente (mTLS) ou, só sem TLS obrigatório, a chave de serviço. */
class ServiceAuthenticationFilterTest {

    private static final String KEY = "test-service-key";
    private static final String CERT_ATTRIBUTE = "jakarta.servlet.request.X509Certificate";

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static X509Certificate certificate(String subject) {
        X509Certificate cert = mock(X509Certificate.class);
        when(cert.getSubjectX500Principal()).thenReturn(new X500Principal(subject));
        return cert;
    }

    private static Authentication run(ServiceAuthenticationFilter filter, MockHttpServletRequest request) throws Exception {
        // A autenticação é lida dentro da cadeia, antes de o filtro seguinte poder limpá-la.
        Authentication[] seen = new Authentication[1];
        filter.doFilter(request, new MockHttpServletResponse(),
                new MockFilterChain() {
                    @Override
                    public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                        seen[0] = SecurityContextHolder.getContext().getAuthentication();
                    }
                });
        return seen[0];
    }

    @Test
    void projectCertificateGivesServiceRoleNamedAfterTheReplica() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/users");
        request.setAttribute(CERT_ATTRIBUTE, new X509Certificate[]{certificate("CN=aisafe-auth-r2,OU=SIDIS,O=ISEP")});

        Authentication auth = run(new ServiceAuthenticationFilter(KEY, true), request);

        assertThat(auth).isNotNull();
        assertThat(auth.getName()).isEqualTo("aisafe-auth-r2");
        assertThat(auth.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_SERVICE");
    }

    @Test
    void certificateWithForeignCommonNameIsNotAService() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/users");
        request.setAttribute(CERT_ATTRIBUTE, new X509Certificate[]{certificate("CN=someone-else,O=Elsewhere")});

        assertThat(run(new ServiceAuthenticationFilter(KEY, true), request)).isNull();
    }

    @Test
    void serviceKeyIsAcceptedOnlyWhenClientCertificateIsNotRequired() throws Exception {
        MockHttpServletRequest withKey = new MockHttpServletRequest("GET", "/internal/users");
        withKey.addHeader(ServiceAuthenticationFilter.HEADER, KEY);

        assertThat(run(new ServiceAuthenticationFilter(KEY, false), withKey)).isNotNull(); // desenvolvimento sem TLS
        SecurityContextHolder.clearContext();
        assertThat(run(new ServiceAuthenticationFilter(KEY, true), withKey)).isNull();     // mTLS obrigatório
    }

    @Test
    void wrongServiceKeyIsRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/users");
        request.addHeader(ServiceAuthenticationFilter.HEADER, "wrong");

        assertThat(run(new ServiceAuthenticationFilter(KEY, false), request)).isNull();
    }

    @Test
    void keyIsMandatoryWhenCertificatesAreNotRequired() {
        assertThatThrownBy(() -> new ServiceAuthenticationFilter(" ", false)).isInstanceOf(IllegalArgumentException.class);
        // Com mTLS obrigatório a chave não é usada, por isso pode faltar.
        new ServiceAuthenticationFilter(null, true);
    }
}
