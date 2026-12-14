package ru.posts.api.channel;

/** Hard cap on channels stored and listed per workspace, independent of the tariff. */
public final class ChannelTechnicalLimit {

    public static final int MAX = 3000;

    private ChannelTechnicalLimit() {}
}
