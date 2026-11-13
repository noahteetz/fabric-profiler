package dev.fabricprofiler.metrics;

/**
 * Non-overlapping slices of a server tick. Together they add up to the full MSPT,
 * so the dashboard can stack them and show where the time went.
 */
public enum Section {
    ENTITIES("entities", "Entities (Physik, Bewegung)", Field.SEC_ENTITIES),
    MOB_AI("mobAi", "Mob AI (Goals, Brain, Sensoren)", Field.SEC_MOB_AI),
    PATHFINDING("pathfinding", "Pathfinding", Field.SEC_PATHFINDING),
    BLOCK_ENTITIES("blockEntities", "Block Entities (Hopper, Öfen …)", Field.SEC_BLOCK_ENTITIES),
    RANDOM_TICKS("randomTicks", "Random Ticks (Pflanzen, Wetter)", Field.SEC_RANDOM_TICKS),
    SPAWNING("spawning", "Mob Spawning", Field.SEC_SPAWNING),
    CHUNKS("chunks", "Chunk-Verwaltung (Laden/Entladen)", Field.SEC_CHUNKS),
    REDSTONE("redstone", "Redstone & Block-Updates", Field.SEC_REDSTONE),
    NETWORK("network", "Netzwerk & Spieler", Field.SEC_NETWORK),
    DATAPACKS("datapacks", "Datapacks / Functions", Field.SEC_DATAPACKS),
    AUTOSAVE("autosave", "Autosave", Field.SEC_AUTOSAVE),
    OTHER("other", "Sonstiges (andere Mods, Welt)", Field.SEC_OTHER);

    public static final Section[] VALUES = values();
    public static final int COUNT = VALUES.length;

    public final String key;
    public final String label;
    public final Field field;

    Section(String key, String label, Field field) {
        this.key = key;
        this.label = label;
        this.field = field;
    }
}
