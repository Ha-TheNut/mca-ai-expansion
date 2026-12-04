package com.mcaaiexpansion.v120;

import java.util.function.BiConsumer;
import java.util.function.Function;

/** Minecraft 1.20.1 stand-in for 1.21's StreamCodec (only what the shared packets use). */
public interface StreamCodec<B, V> {
    V decode(B buf);

    void encode(B buf, V value);

    static <B, V> StreamCodec<B, V> of(BiConsumer<B, V> encoder, Function<B, V> decoder) {
        return new StreamCodec<>() {
            @Override
            public V decode(B buf) {
                return decoder.apply(buf);
            }

            @Override
            public void encode(B buf, V value) {
                encoder.accept(buf, value);
            }
        };
    }
}
