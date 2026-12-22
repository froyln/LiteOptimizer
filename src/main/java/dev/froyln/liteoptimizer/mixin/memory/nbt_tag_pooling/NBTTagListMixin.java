package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import java.io.DataInput;
import java.io.IOException;
import java.util.List;

import com.google.common.collect.Lists;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagList;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.NbtTagPool;

/** Pools canonical primitive and empty-string elements while decoding {@link NBTTagList}. */
@Mixin(NBTTagList.class)
public abstract class NBTTagListMixin extends NBTBase {
    @Shadow
    private List<NBTBase> tagList;

    @Shadow
    private byte tagType;

    @Inject(method = "read", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$readPooled(DataInput input, int depth, NBTSizeTracker sizeTracker, CallbackInfo ci) throws IOException {
        sizeTracker.read(296L);
        if (depth > 512) {
            throw new RuntimeException("Tried to read NBT tag with too high complexity, depth > 512");
        }
        this.tagType = input.readByte();
        int count = input.readInt();
        if (this.tagType == 0 && count > 0) {
            throw new RuntimeException("Missing type on ListTag");
        }
        sizeTracker.read(32L * (long) count);
        this.tagList = Lists.newArrayListWithCapacity(count);
        if (NbtTagPool.isPoolableId(this.tagType)) {
            for (int i = 0; i < count; i++) {
                this.tagList.add(NbtTagPool.readPooledTag(this.tagType, input, sizeTracker));
            }
        } else {
            for (int i = 0; i < count; i++) {
                NBTBase tag = NBTBase.create(this.tagType);
                ((NBTBaseInvoker) tag).liteoptimizer$read(input, depth + 1, sizeTracker);
                this.tagList.add(tag);
            }
        }
        ci.cancel();
    }
}
