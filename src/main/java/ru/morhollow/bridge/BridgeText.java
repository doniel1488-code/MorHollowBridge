package ru.morhollow.bridge;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

final class BridgeText {
    private BridgeText() {
    }

    static String clean(String value, int limit) {
        Objects.requireNonNull(value, "value");
        if (limit <= 0) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        value.codePoints()
                .filter(codePoint -> !Character.isISOControl(codePoint)
                        || Character.isWhitespace(codePoint))
                .limit(limit)
                .forEach(result::appendCodePoint);
        return result.toString().strip();
    }

    static boolean publicMessage(Set<UUID> expected, Set<UUID> recipients) {
        return expected != null
                && recipients != null
                && !expected.isEmpty()
                && recipients.equals(expected);
    }
}
