package ru.posts.contests;

import java.util.List;
import java.util.Set;

public final class ContestTypes {

    public static final String ROULETTE = "roulette";
    public static final String GUESS_NUMBER = "guess_number";
    public static final String RPS = "rps";
    public static final String BATTLESHIP = "battleship";
    public static final String MYSTERY_BOX = "mystery_box";
    public static final String SAFE = "safe";
    public static final String PUZZLE = "puzzle";
    public static final String FIND_PRIZE = "find_prize";
    public static final String PREDICTIONS = "predictions";
    public static final String WINNER_PICKER = "winner_picker";

    public static final List<String> ALL = List.of(
            ROULETTE, GUESS_NUMBER, RPS, BATTLESHIP, MYSTERY_BOX, SAFE, PUZZLE, FIND_PRIZE, PREDICTIONS, WINNER_PICKER);

    public static final Set<String> INTERACTIVE =
            Set.of(ROULETTE, GUESS_NUMBER, RPS, BATTLESHIP, MYSTERY_BOX, SAFE, PUZZLE, FIND_PRIZE, PREDICTIONS);

    private ContestTypes() {}

    public static boolean isKnown(String type) {
        return type != null && ALL.contains(type);
    }

    public static boolean isInteractive(String type) {
        return type != null && INTERACTIVE.contains(type);
    }
}
