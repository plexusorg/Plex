package dev.plex.listener.impl;

import dev.plex.Plex;
import dev.plex.listener.ServerListenerBase;
import dev.plex.util.PlexUtils;
import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.event.block.BlockPreDispenseEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleCreateEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

public class MobListener extends ServerListenerBase
{
    public MobListener(Plex plugin)
    {
        super(plugin);
    }

    private static final DataComponentType ENTITY_DATA = RegistryAccess.registryAccess()
            .getRegistry(RegistryKey.DATA_COMPONENT_TYPE).getOrThrow(NamespacedKey.minecraft("entity_data"));

    private static void sanitizeEgg(ItemStack item)
    {
        if (item != null && item.getType().name().endsWith("_SPAWN_EGG"))
        {
            // Restore the egg's default entity type and discard custom entity data.
            item.resetData(ENTITY_DATA);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent event)
    {
        if (plugin.entities.getStringList("blocked_entities").stream().anyMatch(type -> type.equalsIgnoreCase(event.getEntityType().name())))
        {
            event.setCancelled(true);
            Location location = event.getLocation();
            Collection<Player> coll = location.getNearbyEntitiesByType(Player.class, 10);
            PlexUtils.disabledEffectMultiple(coll.toArray(new Player[coll.size()]), location); // dont let intellij auto correct toArray to an empty array (for efficiency)
            return;
        }

        if (enforceChunkLimits(event.getEntity()))
        {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onVehicleCreate(VehicleCreateEvent event)
    {
        if (enforceChunkLimits(event.getVehicle()))
        {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockPreDispenseEvent event)
    {
        sanitizeEgg(event.getItemStack());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityClick(PlayerInteractEntityEvent event)
    {
        sanitizeEgg(event.getPlayer().getInventory().getItem(event.getHand()));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event)
    {
        if (event.useItemInHand() == Event.Result.DENY)
        {
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)
        {
            sanitizeEgg(event.getItem());
        }
    }

    private boolean enforceChunkLimits(Entity spawning)
    {
        if (spawning instanceof Player)
        {
            return false;
        }
        boolean checkMobs = spawning instanceof LivingEntity && plugin.entities.getBoolean("entity_limit.mob_limit_enabled");
        int mobLimit = plugin.entities.getInt("entity_limit.max_mobs_per_chunk");
        int entityLimit = plugin.entities.getInt("entity_limit.max_entities_per_chunk");
        if (!checkMobs && entityLimit <= 0)
        {
            return false;
        }

        Location location = spawning.getLocation();
        Chunk chunk = spawning.getWorld().getChunkAt(location.getBlockX() >> 4, location.getBlockZ() >> 4, false);
        Entity[] chunkEntities = chunk.getEntities();
        int mobs = 0;
        int entities = 0;
        for (Entity entity : chunkEntities)
        {
            if (entity instanceof Player)
            {
                continue;
            }
            entities++;
            if (checkMobs && entity instanceof LivingEntity)
            {
                mobs++;
            }
        }

        if (entityLimit > 0 && entities >= entityLimit)
        {
            wipeOffendingType(chunk, chunkEntities);
            return true;
        }
        return checkMobs && mobs >= mobLimit;
    }

    private void wipeOffendingType(Chunk origin, Entity[] originEntities)
    {
        EntityType offending = mostCommonType(originEntities);
        if (offending == null)
        {
            return;
        }
        for (Entity entity : originEntities)
        {
            if (entity.getType() == offending)
            {
                entity.remove();
            }
        }
        int radius = Math.max(0, plugin.entities.getInt("entity_limit.entity_wipe_chunk_radius"));
        if (radius == 0)
        {
            return;
        }
        World world = origin.getWorld();
        int originX = origin.getX();
        int originZ = origin.getZ();
        for (int dx = -radius; dx <= radius; dx++)
        {
            for (int dz = -radius; dz <= radius; dz++)
            {
                if (dx == 0 && dz == 0)
                {
                    continue;
                }
                int cx = originX + dx;
                int cz = originZ + dz;
                if (!world.isChunkLoaded(cx, cz))
                {
                    continue;
                }
                Bukkit.getRegionScheduler().execute(plugin, world, cx, cz, () ->
                {
                    if (!world.isChunkLoaded(cx, cz))
                    {
                        return;
                    }
                    for (Entity entity : world.getChunkAt(cx, cz, false).getEntities())
                    {
                        if (entity.getType() == offending)
                        {
                            entity.remove();
                        }
                    }
                });
            }
        }
    }

    private EntityType mostCommonType(Entity[] entities)
    {
        Map<EntityType, Integer> counts = new EnumMap<>(EntityType.class);
        EntityType top = null;
        int topCount = 0;
        for (Entity entity : entities)
        {
            EntityType type = entity.getType();
            if (type == EntityType.PLAYER)
            {
                continue;
            }
            int count = counts.merge(type, 1, Integer::sum);
            if (count > topCount)
            {
                topCount = count;
                top = type;
            }
        }
        return top;
    }
}
