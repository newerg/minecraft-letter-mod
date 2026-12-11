package com.example.blocklettergame;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BlockLetterGame implements ModInitializer {
    public static final String MOD_ID = "blocklettergame";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("BlockLetterGame инициализирован.");

        // Загрузка русского словаря при старте сервера
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            TranslationLoader.load();
        });

        // Регистрация команд
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            GameCommand.register(dispatcher);
        });

        // Регистрация тиков сервера
        ServerTickHandler.register();
    }
}
