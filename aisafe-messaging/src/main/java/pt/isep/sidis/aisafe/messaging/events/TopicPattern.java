package pt.isep.sidis.aisafe.messaging.events;

/** Correspondência de routing keys com a mesma semântica de um topic exchange do AMQP ({@code *} e {@code #}). */
public final class TopicPattern {

    private TopicPattern() {}

    public static boolean matches(String pattern, String routingKey) {
        return matches(pattern.split("\\."), 0, routingKey.split("\\."), 0);
    }

    private static boolean matches(String[] p, int i, String[] k, int j) {
        if (i == p.length) return j == k.length;
        if (p[i].equals("#")) {
            for (int skip = j; skip <= k.length; skip++) {
                if (matches(p, i + 1, k, skip)) return true;
            }
            return false;
        }
        if (j == k.length) return false;
        return (p[i].equals("*") || p[i].equals(k[j])) && matches(p, i + 1, k, j + 1);
    }
}
