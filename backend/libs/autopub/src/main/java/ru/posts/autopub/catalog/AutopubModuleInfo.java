package ru.posts.autopub.catalog;

import java.util.List;
import java.util.Map;

public record AutopubModuleInfo(
        String type,
        String title,
        String description,
        String icon,
        Map<String, Object> configSchema,
        String exampleText,
        List<String> exampleAttachments) {}
