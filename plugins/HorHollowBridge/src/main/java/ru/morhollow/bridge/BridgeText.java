/*
 * Decompiled with https://jar.tools
 */
package ru.morhollow.bridge;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

final class BridgeText {
    private BridgeText() {
    }

    static String clean(String var0, int var1) {
        StringBuilder var2 = new StringBuilder();
        Objects.requireNonNull(var2);
        var0.codePoints().filter((IntPredicate)BridgeText::lambda$clean$0).limit((long)var1).forEach((IntConsumer)var2::appendCodePoint);
        return var2.toString().strip();
    }

    static boolean publicMessage(Set<UUID> var0, Set<UUID> var1) {
        return !(var0.isEmpty()) && (!(!var1.equals(var0)));
    }
}
