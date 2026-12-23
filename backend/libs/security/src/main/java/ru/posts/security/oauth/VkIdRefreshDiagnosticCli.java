package ru.posts.security.oauth;

import java.util.Map;

/**
 * CLI entry for a dedicated test VK ID account. Reads secrets from the environment and prints only
 * the anonymized report.
 *
 * <pre>
 * POSTS_VK_DIAG_TEST_ACCOUNT=true
 * POSTS_VK_DIAG_STRATEGY=SDK_COMPATIBLE
 * ./gradlew :libs:security:vkIdRefreshDiagnostic
 * </pre>
 */
public final class VkIdRefreshDiagnosticCli {

    private VkIdRefreshDiagnosticCli() {}

    public static void main(String[] args) {
        int code = run(args, System.getenv());
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args, Map<String, String> env) {
        try {
            VkIdRefreshDiagnostic.Config config = configFrom(args, env);
            VkIdRefreshDiagnostic diagnostic = new VkIdRefreshDiagnostic();
            VkIdRefreshDiagnostic.Report report = diagnostic.run(config);
            String rendered = VkIdRefreshDiagnostic.redact(report.render(), config);
            System.out.print(rendered);
            return report.scopesReduced() ? 2 : 0;
        } catch (RuntimeException ex) {
            System.err.println(safeMessage(ex.getMessage()));
            return 1;
        }
    }

    static VkIdRefreshDiagnostic.Config configFrom(String[] args, Map<String, String> env) {
        boolean inspectOnly = false;
        String strategyRaw = env.getOrDefault("POSTS_VK_DIAG_STRATEGY", env.get("POSTS_VK_REFRESH_STRATEGY"));
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if ("--inspect".equals(args[i])) {
                    inspectOnly = true;
                } else if ("--strategy".equals(args[i]) && i + 1 < args.length) {
                    strategyRaw = args[++i];
                }
            }
        }
        String tokenUri = first(env, "POSTS_VK_DIAG_TOKEN_URI", "POSTS_CHANNELS_VK_TOKEN_URI");
        if (tokenUri == null || tokenUri.isBlank()) {
            tokenUri = "http://127.0.0.1:8090/oauth2/auth";
        }
        String apiBase = first(env, "POSTS_VK_DIAG_API_BASE_URL", "POSTS_CHANNELS_VK_API_BASE_URL");
        if (apiBase == null || apiBase.isBlank()) {
            apiBase = VkIdRefreshDiagnostic.liveHost(tokenUri) ? "https://api.vk.com" : "http://127.0.0.1:8090";
        }
        return new VkIdRefreshDiagnostic.Config(
                truthy(env.get("POSTS_VK_DIAG_TEST_ACCOUNT")),
                truthy(env.get("POSTS_VK_DIAG_ALLOW_LIVE")),
                tokenUri,
                apiBase,
                first(env, "POSTS_VK_DIAG_CLIENT_ID", "POSTS_CHANNELS_VK_CLIENT_ID"),
                first(env, "POSTS_VK_DIAG_REDIRECT_URI", "POSTS_CHANNELS_VK_REDIRECT_URI"),
                env.get("POSTS_VK_DIAG_DEVICE_ID"),
                env.get("POSTS_VK_DIAG_ACCESS_TOKEN"),
                env.get("POSTS_VK_DIAG_REFRESH_TOKEN"),
                VkRefreshStrategy.parse(strategyRaw),
                !inspectOnly);
    }

    private static String first(Map<String, String> env, String primary, String fallback) {
        String value = env.get(primary);
        if (value != null && !value.isBlank()) {
            return value;
        }
        return env.get(fallback);
    }

    private static boolean truthy(String value) {
        return value != null && ("true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim()));
    }

    private static String safeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "VK ID diagnostic failed";
        }
        return message.replaceAll("(?i)(access_token|refresh_token|device_id|state)=\\S+", "$1=[redacted]");
    }
}
