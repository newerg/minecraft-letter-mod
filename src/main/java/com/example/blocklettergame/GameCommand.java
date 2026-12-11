package com.example.blocklettergame;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public class GameCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("gamestart")
                .then(Commands.argument("interval", StringArgumentType.word())
                        .executes(ctx -> {
                            String intervalStr = StringArgumentType.getString(ctx, "interval");
                            long ticks = parseInterval(intervalStr);
                            if (ticks <= 0) {
                                ctx.getSource().sendFailure(Component.literal("Неверный интервал. Используйте, например, 50s или 30t."));
                                return 0;
                            }
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            GameManager.start(player, ticks);
                            return 1;
                        })));

        dispatcher.register(Commands.literal("gamestop")
                .executes(ctx -> {
                    GameManager.stop();
                    ctx.getSource().sendSuccess(() -> Component.literal("Игра остановлена."), false);
                    return 1;
                }));
    }

    private static long parseInterval(String str) {
        try {
            if (str.endsWith("s")) {
                return Long.parseLong(str.substring(0, str.length() - 1)) * 20L;
            } else if (str.endsWith("t")) {
                return Long.parseLong(str.substring(0, str.length() - 1));
            } else {
                return Long.parseLong(str);
            }
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
