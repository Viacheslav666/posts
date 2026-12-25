package ru.posts.grabber.text;

import java.net.IDN;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects and strips URLs in grabbed post text: schemes, {@code www.}, bare domains with a real
 * TLD (including IDN such as {@code .рф}), short links, and VK wiki markup {@code [url|label]}.
 *
 * <p>A token like {@code конец.Начало} is not a link: the suffix after the last dot must be a known
 * TLD. VK mentions {@code [id123|Name]}, {@code [club123|Group]}, {@code [public123|Page]} and
 * {@code [event123|Event]} are treated as links: detection keeps them, stripping leaves the label.
 */
public final class LinkDetector {

    private static final Pattern EXPLICIT_URL = Pattern.compile("(?iu)(?:https?://|www\\.)[^\\s<>\\[\\]()\"']+");

    private static final Pattern WIKI_LINK = Pattern.compile("\\[([^\\]|]+)\\|([^\\]]*)\\]");

    private static final Pattern BARE_DOMAIN = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}-])"
            + "(?:[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?\\.)+"
            + "(?:xn--[\\p{L}\\p{N}-]{2,59}|[\\p{L}]{2,24})"
            + "(?::\\d{2,5})?"
            + "(?:/[^\\s<>\\[\\]()\"']*)?");

    private static final Pattern VK_MENTION_TARGET = Pattern.compile("(?iu)^(?:id|club|public|event)\\d+$");

    private static final Pattern TRAILING_PUNCT = Pattern.compile("[.,;:!?…]+$");

    /**
     * ISO 3166-1 alpha-2 ccTLDs plus commonly used gTLDs and IDN TLDs. Two-letter codes that are
     * not assigned (for example {@code js}) are omitted so {@code Node.js} is not a link.
     */
    private static final Set<String> TLDS = Set.of(
            "ac",
            "ad",
            "ae",
            "af",
            "ag",
            "ai",
            "al",
            "am",
            "ao",
            "aq",
            "ar",
            "as",
            "at",
            "au",
            "aw",
            "ax",
            "az",
            "ba",
            "bb",
            "bd",
            "be",
            "bf",
            "bg",
            "bh",
            "bi",
            "bj",
            "bl",
            "bm",
            "bn",
            "bo",
            "bq",
            "br",
            "bs",
            "bt",
            "bv",
            "bw",
            "by",
            "bz",
            "ca",
            "cc",
            "cd",
            "cf",
            "cg",
            "ch",
            "ci",
            "ck",
            "cl",
            "cm",
            "cn",
            "co",
            "cr",
            "cu",
            "cv",
            "cw",
            "cx",
            "cy",
            "cz",
            "de",
            "dj",
            "dk",
            "dm",
            "do",
            "dz",
            "ec",
            "ee",
            "eg",
            "eh",
            "er",
            "es",
            "et",
            "eu",
            "fi",
            "fj",
            "fk",
            "fm",
            "fo",
            "fr",
            "ga",
            "gb",
            "gd",
            "ge",
            "gf",
            "gg",
            "gh",
            "gi",
            "gl",
            "gm",
            "gn",
            "gp",
            "gq",
            "gr",
            "gs",
            "gt",
            "gu",
            "gw",
            "gy",
            "hk",
            "hm",
            "hn",
            "hr",
            "ht",
            "hu",
            "id",
            "ie",
            "il",
            "im",
            "in",
            "io",
            "iq",
            "ir",
            "is",
            "it",
            "je",
            "jm",
            "jo",
            "jp",
            "ke",
            "kg",
            "kh",
            "ki",
            "km",
            "kn",
            "kp",
            "kr",
            "kw",
            "ky",
            "kz",
            "la",
            "lb",
            "lc",
            "li",
            "lk",
            "lr",
            "ls",
            "lt",
            "lu",
            "lv",
            "ly",
            "ma",
            "mc",
            "md",
            "me",
            "mf",
            "mg",
            "mh",
            "mk",
            "ml",
            "mm",
            "mn",
            "mo",
            "mp",
            "mq",
            "mr",
            "ms",
            "mt",
            "mu",
            "mv",
            "mw",
            "mx",
            "my",
            "mz",
            "na",
            "nc",
            "ne",
            "nf",
            "ng",
            "ni",
            "nl",
            "no",
            "np",
            "nr",
            "nu",
            "nz",
            "om",
            "pa",
            "pe",
            "pf",
            "pg",
            "ph",
            "pk",
            "pl",
            "pm",
            "pn",
            "pr",
            "ps",
            "pt",
            "pw",
            "py",
            "qa",
            "re",
            "ro",
            "rs",
            "ru",
            "rw",
            "sa",
            "sb",
            "sc",
            "sd",
            "se",
            "sg",
            "sh",
            "si",
            "sj",
            "sk",
            "sl",
            "sm",
            "sn",
            "so",
            "sr",
            "ss",
            "st",
            "su",
            "sv",
            "sx",
            "sy",
            "sz",
            "tc",
            "td",
            "tf",
            "tg",
            "th",
            "tj",
            "tk",
            "tl",
            "tm",
            "tn",
            "to",
            "tr",
            "tt",
            "tv",
            "tw",
            "tz",
            "ua",
            "ug",
            "uk",
            "um",
            "us",
            "uy",
            "uz",
            "va",
            "vc",
            "ve",
            "vg",
            "vi",
            "vn",
            "vu",
            "wf",
            "ws",
            "ye",
            "yt",
            "za",
            "zm",
            "zw",
            "com",
            "org",
            "net",
            "edu",
            "gov",
            "mil",
            "int",
            "info",
            "biz",
            "name",
            "pro",
            "museum",
            "aero",
            "coop",
            "jobs",
            "travel",
            "mobi",
            "asia",
            "cat",
            "tel",
            "xxx",
            "post",
            "app",
            "dev",
            "page",
            "blog",
            "shop",
            "store",
            "online",
            "site",
            "website",
            "space",
            "tech",
            "cloud",
            "club",
            "live",
            "news",
            "media",
            "world",
            "today",
            "email",
            "group",
            "agency",
            "digital",
            "network",
            "studio",
            "design",
            "photo",
            "video",
            "art",
            "wiki",
            "press",
            "link",
            "click",
            "top",
            "xyz",
            "icu",
            "vip",
            "work",
            "fun",
            "one",
            "life",
            "plus",
            "center",
            "global",
            "systems",
            "software",
            "tools",
            "zone",
            "city",
            "host",
            "рф",
            "рус",
            "укр",
            "бел",
            "қаз",
            "срб",
            "ею",
            "онлайн",
            "сайт",
            "ком",
            "xn--p1ai",
            "xn--p1acf",
            "xn--j1amh",
            "xn--90ais",
            "xn--80ao21a",
            "xn--90a3ac",
            "xn--q9jyb4c",
            "xn--80asehdb",
            "xn--80aswg",
            "xn--j1aef");

    private LinkDetector() {}

    public static boolean containsLink(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return !findSpans(text).isEmpty();
    }

    public static String stripLinks(String text) {
        if (text == null || text.isBlank()) {
            return text == null ? "" : text;
        }
        List<Span> spans = findSpans(text);
        if (spans.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text);
        for (int i = spans.size() - 1; i >= 0; i--) {
            Span span = spans.get(i);
            out.replace(span.start, span.end, span.replacement);
        }
        return out.toString()
                .replaceAll("[ \\t]{2,}", " ")
                .replaceAll(" *\\n *", "\n")
                .trim();
    }

    static boolean looksLikeLinkToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String token = trimUrl(raw.trim());
        if (token.isEmpty()) {
            return false;
        }
        if (VK_MENTION_TARGET.matcher(token).matches()) {
            return true;
        }
        if (EXPLICIT_URL.matcher(token).find()) {
            return true;
        }
        Matcher bare = BARE_DOMAIN.matcher(token);
        while (bare.find()) {
            if (isBareDomainMatch(token, bare.start(), bare.end())) {
                return true;
            }
        }
        return false;
    }

    private static List<Span> findSpans(String text) {
        List<Span> spans = new ArrayList<>();
        boolean[] covered = new boolean[text.length()];

        Matcher wiki = WIKI_LINK.matcher(text);
        while (wiki.find()) {
            String target = wiki.group(1).trim();
            if (looksLikeLinkToken(target)) {
                String label = wiki.group(2) == null ? "" : wiki.group(2);
                spans.add(new Span(wiki.start(), wiki.end(), label));
                mark(covered, wiki.start(), wiki.end());
            }
        }

        Matcher explicit = EXPLICIT_URL.matcher(text);
        while (explicit.find()) {
            int start = explicit.start();
            int end = trimEnd(text, start, explicit.end());
            if (end > start && !overlaps(covered, start, end)) {
                spans.add(new Span(start, end, ""));
                mark(covered, start, end);
            }
        }

        Matcher bare = BARE_DOMAIN.matcher(text);
        while (bare.find()) {
            int start = bare.start();
            int end = trimEnd(text, start, bare.end());
            if (end > start && !overlaps(covered, start, end) && isBareDomainMatch(text, start, end)) {
                spans.add(new Span(start, end, ""));
                mark(covered, start, end);
            }
        }

        spans.sort((a, b) -> Integer.compare(a.start, b.start));
        return spans;
    }

    private static boolean isBareDomainMatch(String text, int start, int end) {
        String raw = text.substring(start, end);
        String token = trimUrl(raw);
        if (token.isEmpty()) {
            return false;
        }
        String host = hostOf(token);
        if (host.isEmpty() || !host.contains(".")) {
            return false;
        }
        String tld = host.substring(host.lastIndexOf('.') + 1);
        return isKnownTld(tld);
    }

    private static String hostOf(String token) {
        String value = token;
        int scheme = value.indexOf("://");
        if (scheme >= 0) {
            value = value.substring(scheme + 3);
        }
        if (value.regionMatches(true, 0, "www.", 0, 4)) {
            value = value.substring(4);
        }
        int slash = indexOfAny(value, '/', '?', '#');
        if (slash >= 0) {
            value = value.substring(0, slash);
        }
        int colon = value.lastIndexOf(':');
        if (colon > 0
                && colon < value.length() - 1
                && value.substring(colon + 1).chars().allMatch(Character::isDigit)) {
            value = value.substring(0, colon);
        }
        int at = value.lastIndexOf('@');
        if (at >= 0) {
            value = value.substring(at + 1);
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static boolean isKnownTld(String tld) {
        if (tld == null || tld.isBlank()) {
            return false;
        }
        String lower = tld.toLowerCase(Locale.ROOT);
        if (TLDS.contains(lower)) {
            return true;
        }
        try {
            String ascii = IDN.toASCII(lower, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
            if (TLDS.contains(ascii)) {
                return true;
            }
            String unicode = IDN.toUnicode(lower).toLowerCase(Locale.ROOT);
            return TLDS.contains(unicode);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String trimUrl(String raw) {
        return TRAILING_PUNCT.matcher(raw).replaceAll("");
    }

    private static int trimEnd(String text, int start, int end) {
        int cursor = end;
        while (cursor > start) {
            char ch = text.charAt(cursor - 1);
            if (ch == '.' || ch == ',' || ch == ';' || ch == ':' || ch == '!' || ch == '?' || ch == '…') {
                cursor--;
                continue;
            }
            break;
        }
        return cursor;
    }

    private static int indexOfAny(String value, char... chars) {
        int best = -1;
        for (char ch : chars) {
            int idx = value.indexOf(ch);
            if (idx >= 0 && (best < 0 || idx < best)) {
                best = idx;
            }
        }
        return best;
    }

    private static void mark(boolean[] covered, int start, int end) {
        for (int i = start; i < end && i < covered.length; i++) {
            covered[i] = true;
        }
    }

    private static boolean overlaps(boolean[] covered, int start, int end) {
        for (int i = start; i < end && i < covered.length; i++) {
            if (covered[i]) {
                return true;
            }
        }
        return false;
    }

    private record Span(int start, int end, String replacement) {}
}
