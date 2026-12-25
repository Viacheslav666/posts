package ru.posts.contests;

public record ContestOutcome(String status, boolean won, String prizeHint, String replyText, String detail) {

    public static ContestOutcome win(String prizeHint, String replyText) {
        return new ContestOutcome("win", true, prizeHint, replyText, null);
    }

    public static ContestOutcome lose(String replyText) {
        return new ContestOutcome("lose", false, null, replyText, null);
    }

    public static ContestOutcome invalid(String replyText) {
        return new ContestOutcome("invalid", false, null, replyText, null);
    }

    public static ContestOutcome of(String status, String replyText) {
        return new ContestOutcome(status, false, null, replyText, null);
    }
}
