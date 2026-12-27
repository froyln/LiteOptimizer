package dev.froyln.liteoptimizer.mixin.world.scheduled_tick_buckets;

import dev.froyln.liteoptimizer.world.ScheduledTickBuckets;
import java.util.TreeSet;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(WorldServer.class)
public abstract class WorldServerMixin {
    @Redirect(method = "<init>", at = @At(value = "NEW", target = "java/util/TreeSet", ordinal = 0, remap = false))
    private TreeSet<NextTickListEntry> liteoptimizer$orderedTicks() {
        return new ScheduledTickBuckets();
    }
}
