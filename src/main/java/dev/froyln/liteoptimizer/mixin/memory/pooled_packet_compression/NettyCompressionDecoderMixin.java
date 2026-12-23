package dev.froyln.liteoptimizer.mixin.memory.pooled_packet_compression;

import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.DecoderException;

import net.minecraft.network.NettyCompressionDecoder;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.PacketCompressionHelper;

/** Zero-copy decompression, pooled heap buffers, capped scratch reuse, and native zlib cleanup. */
@Mixin(NettyCompressionDecoder.class)
public abstract class NettyCompressionDecoderMixin extends ByteToMessageDecoder {
    @Shadow @Final
    private Inflater inflater;

    @Shadow
    private int threshold;

    @Unique
    private byte[] liteoptimizer$compressedBuffer;

    @Unique
    private boolean liteoptimizer$closed;

    @Inject(method = "decode", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$decodeFast(
        ChannelHandlerContext ctx,
        ByteBuf in,
        List<Object> out,
        CallbackInfo ci
    ) throws DataFormatException {
        if (in.readableBytes() == 0) {
            ci.cancel();
            return;
        }
        int uncompressedSize = PacketCompressionHelper.readVarInt(in);
        if (uncompressedSize == 0) {
            PacketCompressionHelper.emit(out, in.readRetainedSlice(in.readableBytes()));
            ci.cancel();
            return;
        }
        if (uncompressedSize < 0 || uncompressedSize < this.threshold) {
            throw new DecoderException(
                "Badly compressed packet - size of " + uncompressedSize + " is below server threshold of " + this.threshold
            );
        }
        if (uncompressedSize > PacketCompressionHelper.MAX_UNCOMPRESSED_SIZE) {
            throw new DecoderException(
                "Badly compressed packet - size of " + uncompressedSize + " is larger than protocol maximum of "
                    + PacketCompressionHelper.MAX_UNCOMPRESSED_SIZE
            );
        }
        int readable = in.readableBytes();
        if (in.hasArray()) {
            this.inflater.setInput(in.array(), in.arrayOffset() + in.readerIndex(), readable);
            in.readerIndex(in.readerIndex() + readable);
        } else {
            byte[] scratch = PacketCompressionHelper.acquireScratch(this.liteoptimizer$compressedBuffer, readable);
            if (readable <= PacketCompressionHelper.MAX_REUSABLE_BUFFER) {
                this.liteoptimizer$compressedBuffer = scratch;
            }
            in.readBytes(scratch, 0, readable);
            this.inflater.setInput(scratch, 0, readable);
        }
        try {
            PacketCompressionHelper.emit(out, PacketCompressionHelper.inflateToBuffer(ctx, this.inflater, uncompressedSize));
        } finally {
            this.inflater.reset();
        }
        ci.cancel();
    }

    @Override
    protected void handlerRemoved0(ChannelHandlerContext ctx) throws Exception {
        super.handlerRemoved0(ctx);
        if (!this.liteoptimizer$closed) {
            this.liteoptimizer$closed = true;
            this.inflater.end();
            this.liteoptimizer$compressedBuffer = null;
        }
    }
}
