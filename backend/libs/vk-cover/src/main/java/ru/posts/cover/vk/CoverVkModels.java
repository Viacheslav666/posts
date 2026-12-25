package ru.posts.cover.vk;

public final class CoverVkModels {

    private CoverVkModels() {}

    public record SubscriberSnapshot(String name, String photoUrl) {}

    public record GroupStats(int members, int views, int posts) {}
}
