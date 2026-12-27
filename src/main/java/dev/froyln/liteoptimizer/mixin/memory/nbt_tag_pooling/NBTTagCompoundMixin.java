package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import java.io.DataInput;
import java.io.IOException;
import java.util.Map;

import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ReportedException;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.memory.NbtTagPool;
import dev.froyln.liteoptimizer.memory.CommonNbtKeys;

/** Pools canonical primitive and empty-string NBT tags in compound setters and {@code readNBT}. */
@Mixin(NBTTagCompound.class)
public abstract class NBTTagCompoundMixin {
    @Inject(method = "readKey", at = @At("RETURN"), cancellable = true)
    private static void liteoptimizer$canonicalKey(DataInput input, NBTSizeTracker tracker, CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(CommonNbtKeys.canonical(cir.getReturnValue()));
    }

    @Shadow @Final
    private Map<String, NBTBase> tagMap;

    @Inject(method = "setByte", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledByte(String key, byte value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofByte(value));
        ci.cancel();
    }

    @Inject(method = "setShort", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledShort(String key, short value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofShort(value));
        ci.cancel();
    }

    @Inject(method = "setInteger", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledInt(String key, int value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofInt(value));
        ci.cancel();
    }

    @Inject(method = "setLong", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledLong(String key, long value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofLong(value));
        ci.cancel();
    }

    @Inject(method = "setFloat", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledFloat(String key, float value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofFloat(value));
        ci.cancel();
    }

    @Inject(method = "setDouble", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledDouble(String key, double value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofDouble(value));
        ci.cancel();
    }

    @Inject(method = "setString", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$setPooledString(String key, String value, CallbackInfo ci) {
        this.tagMap.put(key, NbtTagPool.ofString(value));
        ci.cancel();
    }

    @Inject(method = "readNBT", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$readPooled(
        byte id,
        String key,
        DataInput input,
        int depth,
        NBTSizeTracker sizeTracker,
        CallbackInfoReturnable<NBTBase> cir
    ) {
        if (!NbtTagPool.isPoolableId(id)) {
            return;
        }
        try {
            cir.setReturnValue(NbtTagPool.readPooledTag(id, input, sizeTracker));
        } catch (IOException ioe) {
            CrashReport report = CrashReport.makeCrashReport(ioe, "Loading NBT data");
            CrashReportCategory category = report.makeCategory("NBT Tag");
            category.addCrashSection("Tag name", key);
            category.addCrashSection("Tag type", Byte.valueOf(id));
            throw new ReportedException(report);
        }
    }
}
