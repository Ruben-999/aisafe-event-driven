package pt.isep.sidis.aisafe.messaging;

import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.TopicPattern;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoutingTest {

    @Test
    void topicPatternsFollowAmqpSemantics() {
        assertThat(TopicPattern.matches("aircraft.#", "aircraft.aircraft.registered")).isTrue();
        assertThat(TopicPattern.matches("aircraft.#", "aircraft")).isTrue();
        assertThat(TopicPattern.matches("aircraft.*.registered", "aircraft.model.registered")).isTrue();
        assertThat(TopicPattern.matches("aircraft.*", "aircraft.aircraft.registered")).isFalse();
        assertThat(TopicPattern.matches("#.status-changed", "aircraft.aircraft.status-changed")).isTrue();
        assertThat(TopicPattern.matches("routes.route.*", "routes.route")).isFalse();
    }

    @Test
    void everyInstanceAgreesOnTheOwnerAndKeysAreSpreadAcrossOwners() {
        Partitioner a = new Partitioner(2);
        Partitioner b = new Partitioner(2);
        assertThat(a.ownerOf("CS-TUA")).isEqualTo(b.ownerOf("CS-TUA")).isBetween(1, 2);
        long ownedBy1 = IntStream.range(0, 1000).filter(i -> a.ownerOf("KEY-" + i) == 1).count();
        assertThat(ownedBy1).isBetween(400L, 600L);
        assertThatThrownBy(() -> a.ownerOf(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void roleSides() {
        assertThat(AisafeRole.ALL.hasCommandSide() && AisafeRole.ALL.hasQuerySide()).isTrue();
        assertThat(AisafeRole.QUERY.hasCommandSide()).isFalse();
        assertThat(AisafeRole.COMMAND.hasQuerySide()).isFalse();
    }
}
