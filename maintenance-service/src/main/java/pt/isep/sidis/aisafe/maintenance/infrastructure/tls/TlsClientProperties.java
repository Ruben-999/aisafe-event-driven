package pt.isep.sidis.aisafe.maintenance.infrastructure.tls;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Certificados usados por este componente quando CHAMA outros (prefixo {@code aisafe.tls.client}).
 * Sem valores → HTTP simples (desenvolvimento). Com valores → HTTPS e, havendo keystore, mTLS: a réplica
 * apresenta o seu certificado (CN=aisafe-maintenance-rX) e só confia em servidores assinados pela CA do projeto.
 */
@ConfigurationProperties(prefix = "aisafe.tls.client")
public record TlsClientProperties(String keyStore, String keyStorePassword,
                                  String trustStore, String trustStorePassword) {

    public boolean enabled() {
        return trustStore != null && !trustStore.isBlank();
    }
}
