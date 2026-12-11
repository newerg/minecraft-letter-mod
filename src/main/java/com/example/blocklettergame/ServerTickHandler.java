package com.example.blocklettergame;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;

public class ServerTickHandler {
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(GameManager::tick);
    }
}
