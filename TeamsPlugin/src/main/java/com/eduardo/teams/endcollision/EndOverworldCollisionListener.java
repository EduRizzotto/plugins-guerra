package com.eduardo.teams.endcollision;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;

public class EndOverworldCollisionListener implements Listener {

    private final EndOverworldCollisionManager manager;

    public EndOverworldCollisionListener(EndOverworldCollisionManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (manager.isEnabled()) {
            manager.enqueueChunk(event.getChunk());
        }
    }
}
