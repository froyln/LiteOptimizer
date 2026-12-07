package dev.froyln.liteoptimizer.dev;

import net.minecraft.client.Minecraft;

/** Keeps the integrated client's shutdown task off the dedicated server path. */
final class ClientParityShutdown {
    private ClientParityShutdown() {
    }

    static void schedule() {
        Minecraft.getMinecraft().addScheduledTask(() -> Minecraft.getMinecraft().shutdown());
    }
}
