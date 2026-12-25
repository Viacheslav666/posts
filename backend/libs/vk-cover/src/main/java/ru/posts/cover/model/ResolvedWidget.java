package ru.posts.cover.model;

/** Runtime values resolved for a widget before Java2D painting. */
public record ResolvedWidget(
        CoverWidget widget, String text, String secondaryText, byte[] imageBytes, String avatarHint) {

    public static ResolvedWidget text(CoverWidget widget, String text) {
        return new ResolvedWidget(widget, text, null, null, null);
    }

    public static ResolvedWidget text(CoverWidget widget, String text, String secondary) {
        return new ResolvedWidget(widget, text, secondary, null, null);
    }

    public static ResolvedWidget image(CoverWidget widget, byte[] bytes, String caption) {
        return new ResolvedWidget(widget, caption, null, bytes, null);
    }
}
