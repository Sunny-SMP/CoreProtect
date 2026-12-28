package net.coreprotect.database.lookup;

import org.bukkit.Material;

import net.coreprotect.utility.MaterialUtils;

/**
 * Names the mob inside a logged spawner. Block rows store it as an entity ID in their data column.
 */
public final class SpawnerLookup {

    private SpawnerLookup() {
        throw new IllegalStateException("Utility class");
    }

    /** Returns the mob, such as {@code minecraft:zombie}, or null if this is not a spawner or its mob is not known. */
    public static String mobType(final int materialId, final int data) {
        if (data <= 0 || MaterialUtils.getType(materialId) != Material.SPAWNER) {
            return null;
        }
        final String mobType = EntityInteractionLookup.entityTooltipType(data);
        return "unknown".equals(mobType) ? null : mobType;
    }

    /** Puts the mob in front of the block name, such as {@code zombie spawner}. */
    public static String displayName(final String blockName, final String mobType) {
        return mobType == null ? blockName : InspectorLookup.displayTarget(mobType) + " " + blockName;
    }
}
