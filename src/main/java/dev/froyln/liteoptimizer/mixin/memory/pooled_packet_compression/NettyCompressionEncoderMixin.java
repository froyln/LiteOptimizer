package dev.froyln.liteoptimizer.mixin.memory.pooled_packet_compression;

import java.util.zip.Deflater;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

import net.minecraft.network.NettyCompressionEncoder;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.PacketCompressionHelper;

/** Zero-copy heap compression, capped scratch buffer reuse, and native zlib cleanup on removal. */
@Mixin(NettyCompressionEncoder.class)
public abstract class NettyCompressionEncoderMixin extends MessageToByteEncoder<ByteBuf> {
    @Unique
    private static final byte[] liteoptimizer$emptyInput = new byte[0];

    @Shadow @Final
    private byte[] buffer;

    @Shadow @Final
    private Deflater deflater;

    @Shadow
    private int threshold;

    @Unique
    private byte[] liteoptimizer$inputBuffer;

    @Unique
    private boolean liteoptimizer$closed;

    @Inject(
        method = "encode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Lio/netty/buffer/ByteBuf;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$encodeFast(ChannelHandlerContext ctx, ByteBuf in, ByteBuf out, CallbackInfo ci) {
        int readable = in.readableBytes();
        if (readable < this.threshold) {
            PacketCompressionHelper.writeVarInt(out, 0);
            out.writeBytes(in);
            ci.cancel();
            return;
        }
        PacketCompressionHelper.writeVarInt(out, readable);
        if (in.hasArray()) {
            this.deflater.setInput(in.array(), in.arrayOffset() + in.readerIndex(), readable);
            in.readerIndex(in.readerIndex() + readable);
        } else {
            byte[] scratch = PacketCompressionHelper.acquireScratch(this.liteoptimizer$inputBuffer, readable);
            if (readable <= PacketCompressionHelper.MAX_REUSABLE_BUFFER) {
                this.liteoptimizer$inputBuffer = scratch;
            }
            in.readBytes(scratch, 0, readable);
            this.deflater.setInput(scratch, 0, readable);
        }
        try {
            this.deflater.finish();
            while (!this.deflater.finished()) {
                int written = this.deflater.deflate(this.buffer);
                out.writeBytes(this.buffer, 0, written);
            }
        } finally {
            this.deflater.reset();
            // Java 8 reset clears offsets but still holds the previous input array.
            this.deflater.setInput(liteoptimizer$emptyInput);
        }
        ci.cancel();
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        super.handlerRemoved(ctx);
        if (!this.liteoptimizer$closed) {
            this.liteoptimizer$closed = true;
            this.deflater.end();
            this.liteoptimizer$inputBuffer = null;
        }
    }
}
