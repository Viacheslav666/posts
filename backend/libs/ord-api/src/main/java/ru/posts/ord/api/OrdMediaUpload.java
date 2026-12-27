package ru.posts.ord.api;

/** Binary media payload uploaded to an ORD provider before creative upsert. */
public record OrdMediaUpload(String externalId, String filename, String contentType, byte[] bytes) {

    public OrdMediaUpload {
        if (externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("externalId is required");
        }
        bytes = bytes == null ? new byte[0] : bytes;
    }
}
