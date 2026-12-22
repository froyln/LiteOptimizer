package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import java.io.DataInput;
import java.io.IOException;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTSizeTracker;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes package-private {@code NBTBase.read} for non-poolable list element decoding. */
@Mixin(NBTBase.class)
public interface NBTBaseInvoker {
    @Invoker("read")
    void liteoptimizer$read(DataInput input, int depth, NBTSizeTracker sizeTracker) throws IOException;
}
