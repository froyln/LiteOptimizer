package dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.froyln.liteoptimizer.memory.ServerWorldCleanup;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.Uninterruptibles;
import net.minecraft.server.integrated.IntegratedServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(IntegratedServer.class)
public abstract class IntegratedServerMixin {
    @Redirect(method = "initiateShutdown", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/google/common/util/concurrent/Futures;getUnchecked(Ljava/util/concurrent/Future;)Ljava/lang/Object;"))
    private Object liteoptimizer$awaitLogout(Future<?> logout) {
        Thread server = ServerWorldCleanup.getServerThread(this);
        while (!logout.isDone()) {
            // Local disconnect can stop the server between queuing logout and the next tick.
            // A live server must always finish its work, even during a slow world save.
            if (server != null && server.getState() == Thread.State.TERMINATED && logout.cancel(false)) {
                return null;
            }
            try {
                return Uninterruptibles.getUninterruptibly(logout, 100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException retry) {
                // Recheck the thread without imposing a shutdown deadline.
            } catch (ExecutionException failed) {
                break; // Preserve vanilla's unchecked exception wrapping below.
            }
        }
        return Futures.getUnchecked(logout);
    }
}
