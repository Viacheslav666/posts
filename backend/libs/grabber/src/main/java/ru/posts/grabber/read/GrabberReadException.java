package ru.posts.grabber.read;

/** VK read (preview or screen-name resolve) failed before or during the ingest call. */
public class GrabberReadException extends RuntimeException {

    private final String code;

    public GrabberReadException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
