package ru.morhollow.bridge;

import java.util.Set;
import java.util.UUID;

final class BridgeText {
    private BridgeText() {}

    static String clean(String input, int maxCodePoints) {
        if (input == null || maxCodePoints < 1) return "";
        StringBuilder result = new StringBuilder();
        input.codePoints()
                .filter(cp -> !Character.isISOControl(cp) || cp == '\n' || cp == '\t')
                .limit(maxCodePoints)
                .forEach(result::appendCodePoint);
        return result.toString().strip();
    }

    static boolean publicMessage(Set<UUID> online, Set<UUID> recipients) {
        return !online.isEmpty() && recipients.equals(online);
    }
}
