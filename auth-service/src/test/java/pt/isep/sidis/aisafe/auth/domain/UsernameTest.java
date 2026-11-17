package pt.isep.sidis.aisafe.auth.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UsernameTest {

    @Test
    void normalizesToLowercaseAndTrims() {
        assertThat(new Username("  Admin.User ").value()).isEqualTo("admin.user");
    }

    @Test
    void equalityIsByValue() {
        assertThat(new Username("atcc")).isEqualTo(new Username("ATCC")).hasSameHashCodeAs(new Username("atcc"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ab", "has space", "ümlaut", "way-too-long-username-over-thirty-chars", "semi;colon"})
    void rejectsInvalidUsernames(String raw) {
        assertThatThrownBy(() -> new Username(raw)).isInstanceOf(IllegalArgumentException.class);
    }
}
