package dev.froyln.liteoptimizer.mixin.memory.pooled_packet_compression;

import java.util.List;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import net.minecraft.network.NettyVarint21FrameDecoder;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.PacketCompressionHelper;

/** Reads 21-bit frame lengths inline and emits retained slices without temporary buffers. */
@Mixin(NettyVarint21FrameDecoder.class)
public abstract class NettyVarint21FrameDecoderMixin {
    @Inject(method = "decode", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$decodeFast(
        ChannelHandlerContext ctx,
        ByteBuf in,
        List<Object> out,
        CallbackInfo ci
    ) {
        in.markReaderIndex();
        int length = PacketCompressionHelper.readVarInt21(in);
        if (length < 0 || in.readableBytes() < length) {
            in.resetReaderIndex();
            ci.cancel();
            return;
        }
        PacketCompressionHelper.emit(out, in.readRetainedSlice(length));
        ci.cancel();
    }
}
