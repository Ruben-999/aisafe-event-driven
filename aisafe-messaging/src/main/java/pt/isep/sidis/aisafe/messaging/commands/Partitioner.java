package pt.isep.sidis.aisafe.messaging.commands;

/**
 * Escolhe a instância dona de um agregado (Desenho §5.3): {@code floorMod(hash(chave), instâncias) + 1}. A mesma
 * função em todas as instâncias → todas concordam sobre a dona sem coordenação. O número de instâncias é fixo;
 * mudá-lo obrigaria a redistribuir os agregados (fora do âmbito).
 */
public final class Partitioner {

    private final int instances;

    public Partitioner(int instances) {
        if (instances < 1) throw new IllegalArgumentException("instances must be >= 1");
        this.instances = instances;
    }

    /** Dona (1..instâncias) da chave. A chave deve vir normalizada (ex. matrícula em maiúsculas). */
    public int ownerOf(String partitionKey) {
        if (partitionKey == null || partitionKey.isBlank()) {
            throw new IllegalArgumentException("Partition key is required.");
        }
        return Math.floorMod(partitionKey.hashCode(), instances) + 1;
    }

    public int instances() {
        return instances;
    }
}
