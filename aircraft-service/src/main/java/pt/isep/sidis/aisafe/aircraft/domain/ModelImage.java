package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Value Object — imagem ou diagrama técnico opcional do modelo (US202): URL ou Base64. */
@Embeddable
public class ModelImage {

    @Column(name = "image_data", columnDefinition = "TEXT")
    private String data;

    protected ModelImage() {} // JPA

    public ModelImage(String data) {
        if (data == null || data.isBlank()) {
            throw new IllegalArgumentException("Image data cannot be empty.");
        }
        this.data = data.trim();
    }

    public String value() {
        return data;
    }
}
