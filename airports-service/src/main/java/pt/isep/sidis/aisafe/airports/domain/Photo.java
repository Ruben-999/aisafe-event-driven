package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Value Object — fotografia do aeroporto (US207): URL obrigatório, legenda opcional. */
@Embeddable
public class Photo {

    @Column(name = "photo_url", length = 2000)
    private String url;
    @Column(name = "photo_caption")
    private String caption;

    protected Photo() {} // JPA

    public Photo(String url, String caption) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("Photo URL is required.");
        this.url = url.trim();
        this.caption = caption;
    }

    public String url() { return url; }
    public String caption() { return caption; }
}
