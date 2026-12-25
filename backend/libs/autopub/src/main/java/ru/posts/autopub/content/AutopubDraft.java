package ru.posts.autopub.content;

import java.util.List;
import java.util.Map;

public record AutopubDraft(
        String text, List<String> attachments, Map<String, Object> poll, String dedupKey, boolean skip) {

    public static AutopubDraft of(String text, String dedupKey) {
        return new AutopubDraft(text, List.of(), null, dedupKey, false);
    }

    public static AutopubDraft skip(String reason) {
        return new AutopubDraft(reason, List.of(), null, null, true);
    }
}
