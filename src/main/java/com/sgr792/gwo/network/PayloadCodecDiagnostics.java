package com.sgr792.gwo.network;

import com.mojang.logging.LogUtils;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

/** Adds channel/stage context without changing any wire bytes or swallowing codec failures. */
final class PayloadCodecDiagnostics {
    private static final long LOG_INTERVAL_NANOS = 30_000_000_000L;

    private PayloadCodecDiagnostics() {}

    static <B extends ByteBuf, P> StreamCodec<B, P> wrap(Identifier id, String direction,
                                                        StreamCodec<? super B, P> codec) {
        AtomicLong nextLog = new AtomicLong();
        return wrap(id, direction, codec, (failure, cause) -> {
            long now = System.nanoTime();
            long next = nextLog.get();
            if ((next == 0 || now - next >= 0) && nextLog.compareAndSet(next, now + LOG_INTERVAL_NANOS)) {
                LogUtils.getLogger().error("GWO payload {} {} failed at {} (processedBytes={}, readableBytes={})",
                        failure.channel(), failure.direction(), failure.stage(), failure.processedBytes(),
                        failure.readableBytes(), cause);
            }
        });
    }

    static <B extends ByteBuf, P> StreamCodec<B, P> wrap(Identifier id, String direction,
            StreamCodec<? super B, P> codec, BiConsumer<Failure, Throwable> reporter) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(direction);
        Objects.requireNonNull(codec);
        Objects.requireNonNull(reporter);
        return new StreamCodec<>() {
            @Override public P decode(B buffer) {
                int start = buffer.readerIndex();
                try {
                    return codec.decode(buffer);
                } catch (RuntimeException | LinkageError cause) {
                    Failure failure = new Failure(id, direction, "decode",
                            Math.max(0, buffer.readerIndex() - start), buffer.readableBytes());
                    report(reporter, failure, cause);
                    throw new DecoderException(failure.message(), cause);
                }
            }

            @Override public void encode(B buffer, P value) {
                int start = buffer.writerIndex();
                try {
                    codec.encode(buffer, value);
                } catch (RuntimeException | LinkageError cause) {
                    Failure failure = new Failure(id, direction, "encode",
                            Math.max(0, buffer.writerIndex() - start), buffer.readableBytes());
                    report(reporter, failure, cause);
                    throw new EncoderException(failure.message(), cause);
                }
            }
        };
    }

    private static void report(BiConsumer<Failure, Throwable> reporter, Failure failure, Throwable cause) {
        try {
            reporter.accept(failure, cause);
        } catch (RuntimeException | LinkageError reportingFailure) {
            // A diagnostic backend failure must never hide the packet's original exception.
            if (reportingFailure != cause) cause.addSuppressed(reportingFailure);
        }
    }

    record Failure(Identifier channel, String direction, String stage,
                   int processedBytes, int readableBytes) {
        String message() {
            return "GWO payload " + channel + " " + direction + " " + stage
                    + " failed after " + processedBytes + " bytes";
        }
    }
}
