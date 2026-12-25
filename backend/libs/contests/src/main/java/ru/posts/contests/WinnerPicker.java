package ru.posts.contests;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Deterministic winner selection: shuffle a stable participant list with a seed derived from the
 * protocol inputs, then take the first N unique ids.
 */
public final class WinnerPicker {

    private WinnerPicker() {}

    public static Result pick(List<Long> participants, int winnerCount, String seedMaterial) {
        Objects.requireNonNull(participants, "participants");
        int n = Math.max(0, winnerCount);
        List<Long> unique = uniqueSorted(participants);
        String seedHex = sha256(seedMaterial == null ? "" : seedMaterial);
        long seed = seedFromHex(seedHex);
        List<Long> shuffled = new ArrayList<>(unique);
        Collections.shuffle(shuffled, new Random(seed));
        int take = Math.min(n, shuffled.size());
        List<Long> winners = List.copyOf(shuffled.subList(0, take));
        return new Result(winners, unique, seedHex, unique.size());
    }

    public static String seedMaterial(
            String postKey, List<Long> participants, int winnerCount, String filters, String nonce) {
        List<Long> unique = uniqueSorted(participants);
        return postKey
                + "|"
                + winnerCount
                + "|"
                + (filters == null ? "" : filters)
                + "|"
                + (nonce == null ? "" : nonce)
                + "|"
                + unique;
    }

    static List<Long> uniqueSorted(List<Long> participants) {
        Set<Long> set = new LinkedHashSet<>();
        List<Long> sorted = new ArrayList<>();
        for (Long id : participants) {
            if (id != null && id > 0) {
                sorted.add(id);
            }
        }
        Collections.sort(sorted);
        set.addAll(sorted);
        return List.copyOf(set);
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    static long seedFromHex(String hex) {
        String head = hex.substring(0, 16);
        return Long.parseUnsignedLong(head, 16);
    }

    public record Result(List<Long> winners, List<Long> eligible, String seed, int eligibleCount) {}
}
