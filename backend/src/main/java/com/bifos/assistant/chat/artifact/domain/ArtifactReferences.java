package com.bifos.assistant.chat.artifact.domain;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * HTML 과 CSS 가 불러오는 다른 파일의 주소를 찾는 제한된 parser 다(#530 PR 2).
 *
 * <p>주소를 찾고 보관본에 들어갈 이미지 경로로 바꾼다. 브라우저가 불러오는 자리(사진, 스타일, 프레임, {@code url()},
 * {@code @import}, {@code image-set()})만 본다. 링크({@code <a href>})는 건너뛴다.
 *
 * <p>찾은 주소는 그 파일이 있는 폴더 기준으로 풀어 대화 폴더 안의 상대 경로로 돌려준다. 외부 주소, {@code data:} 주소,
 * {@code /} 로 시작하는 주소, 대화 폴더 위로 올라가는 주소는 {@link ArtifactBundleRejectedException} 으로 거절한다.
 * 묶음 일부만 보관하지 않으려는 것이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ArtifactReferences {

    /** 주소 맨 앞의 scheme 이다. 있으면 외부 주소다. */
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:");

    private static final String CSS_NAME_CHAR = "[-\\w\\x80-\\x{10FFFF}]";
    private static final String CSS_ESCAPE = "\\\\(?:[a-fA-F0-9]{1,6}(?:\\r\\n|[ \\t\\r\\n\\f])?|[^\\r\\n\\f])";
    private static final String CSS_ESCAPED_NAME = "(?<!" + CSS_NAME_CHAR + ")@?" + CSS_NAME_CHAR + "*"
        + CSS_ESCAPE + "(?:" + CSS_NAME_CHAR + "|" + CSS_ESCAPE + ")*";

    /** CSS 주석, 참조, 문자열, 선언 경계를 순서대로 읽는다. */
    private static final Pattern CSS_TOKEN = Pattern.compile(
        "(?is)/\\*.*?(?:\\*/|$)"
            + "|(?<escapedName>" + CSS_ESCAPED_NAME + ")"
            + "|(?<url>(?<![\\w-])url\\(\\s*(?:\"(?<doubleUrl>[^\"]*)\"|'(?<singleUrl>[^']*)'|(?<bareUrl>[^)\\s]*))\\s*\\))"
            + "|(?<importRule>@import\\b)|(?<fontSource>\\bsrc\\s*:)"
            + "|(?<imageSet>(?:-[a-z]+-)?image-set\\()"
            + "|\"(?<doubleString>(?:\\\\.|[^\"\\\\])*)\"|'(?<singleString>(?:\\\\.|[^'\\\\])*)'"
            + "|(?<unsafe>(?<![\\w-])url\\([^;{}]*?\\))"
            + "|(?<boundary>[;{}])|(?<open>\\()|(?<close>\\))");

    /**
     * 원문 그대로 읽고 태그를 찾지 않는 요소다. {@code <style>} 은 CSS 로 읽는다.
     *
     * <p>{@code <noscript>} 는 넣지 않는다. 미리보기는 스크립트가 꺼져 있어 그 안이 보통 마크업으로 그려진다.
     */
    private static final Set<String> RAW_TEXT = Set.of("script", "style", "textarea", "title", "xmp");

    /** 요소마다 불러오는 주소를 담는 속성이다. 모든 요소의 {@code style} 속성은 따로 본다. */
    private static final Map<String, Set<String>> LOADING_ATTRIBUTES = Map.ofEntries(
        Map.entry("img", Set.of("src", "srcset")),
        Map.entry("source", Set.of("src", "srcset")),
        Map.entry("video", Set.of("src", "poster")),
        Map.entry("audio", Set.of("src")),
        Map.entry("track", Set.of("src")),
        Map.entry("input", Set.of("src")),
        Map.entry("iframe", Set.of("src")),
        Map.entry("frame", Set.of("src")),
        Map.entry("embed", Set.of("src")),
        Map.entry("object", Set.of("data")),
        Map.entry("body", Set.of("background")),
        Map.entry("table", Set.of("background")),
        Map.entry("td", Set.of("background")),
        Map.entry("th", Set.of("background")),
        Map.entry("image", Set.of("href", "xlink:href")),
        Map.entry("feimage", Set.of("href", "xlink:href")),
        Map.entry("use", Set.of("href", "xlink:href")));

    /** {@code <link>} 에서 이미지를 불러오는 {@code rel} 값이다. */
    private static final Set<String> IMAGE_LINK_RELS = Set.of("icon", "apple-touch-icon", "mask-icon");

    /** 태그 하나다. 이름과 속성 부분을 나눈다. 따옴표 안의 {@code >} 는 태그 끝이 아니다. */
    private static final Pattern TAG = Pattern.compile(
        "<!--.*?(?:-->|$)|<[!?/][^>]*>?|<([a-zA-Z][^\\s/>]*)((?:\"[^\"]*\"|'[^']*'|[^'\">])*)>?", Pattern.DOTALL);

    /** 속성 하나다. 값은 따옴표로 감쌌거나 감싸지 않았다. */
    private static final Pattern ATTRIBUTE = Pattern.compile(
        "([^\\s\"'>/=]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]*)))?");

    /** 후보 주소 내부의 쉼표는 유지하고, 주소 끝이나 밀도 표기 뒤의 쉼표에서 다음 후보를 읽는다. */
    private static final Pattern SRCSET_URL = Pattern.compile("\\G[,\\s]*([^,\\s]\\S*)(?:(?<=,)|[^,]*,?)");
    private static final Pattern EXTERNAL_LINK_RELS = Pattern.compile(
        "(?:^|\\s)(?:stylesheet|preload|modulepreload|prefetch|preconnect|dns-prefetch|manifest)(?:\\s|$)");

    /** 숫자 문자 참조와 자주 쓰는 이름 참조다. */
    private static final Pattern ENTITY = Pattern.compile("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|amp|quot|apos|lt|gt|colon);");


    /**
     * HTML 이 불러오는 파일들이다. 처음 나온 순서를 지키고 같은 경로는 한 번만 준다.
     *
     * @param path 이 HTML 의 대화 폴더 안 상대 경로
     */
    public static List<String> ofHtml(String path, String html) {
        Set<String> found = new LinkedHashSet<>();
        rewriteHtml(html, (address, image) -> collect(path, address, found));
        return List.copyOf(found);
    }


    /** 외부 이미지를 묶음 안 경로로 바꾸고, 다른 참조는 부르는 쪽에 넘긴다. */
    public static String rewriteHtml(String html, BiFunction<String, Boolean, String> reference) {
        StringBuilder rewritten = new StringBuilder(html.length());
        Matcher tag = TAG.matcher(html);
        int copied = 0;
        int from = 0;
        while (from < html.length() && tag.find(from)) {
            from = tag.end();
            if (tag.group(1) == null) {
                continue;
            }
            String name = tag.group(1).toLowerCase(Locale.ROOT);
            rewritten.append(html, copied, tag.start(2))
                .append(rewriteAttributes(name, tag.group(2), reference));
            copied = tag.end(2);
            if (RAW_TEXT.contains(name)) {
                int close = indexOfIgnoreCase(html, "</" + name, from);
                int end = close < 0 ? html.length() : close;
                if (name.equals("style")) {
                    rewritten.append(html, copied, from).append(rewriteCss(html.substring(from, end), reference));
                    copied = end;
                }
                from = end;
            }
        }
        return rewritten.append(html, copied, html.length()).toString();
    }


    /**
     * CSS 가 불러오는 파일들이다.
     *
     * @param path 이 CSS 의 대화 폴더 안 상대 경로. {@code <style>} 이나 {@code style} 속성이면 그 HTML 의 경로다
     */
    public static List<String> ofCss(String path, String css) {
        Set<String> found = new LinkedHashSet<>();
        rewriteCss(css, (address, image) -> collect(path, address, found));
        return List.copyOf(found);
    }


    /**
     * 대화 폴더 안의 상대 경로를 {@code a/b.png} 모양으로 고른다. {@code ./} 와 {@code ..} 을 풀고 빈 조각을 지운다.
     *
     * @return 고를 수 없으면(빈 경로, 폴더 자체, {@code /} 로 시작) {@code null}. 폴더 위로 올라가면 거절한다
     */
    public static String normalize(String path) {
        if (path == null || path.startsWith("/") || path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) {
            return null;
        }
        return joinInside(new ArrayList<>(), path, path);
    }


    /**
     * 주소 하나를 대화 폴더 안의 상대 경로로 푼다.
     *
     * @return 따라갈 것이 없으면(빈 주소, {@code #} 로 시작하는 문서 안 주소) {@code null}
     */
    public static String resolve(String from, String reference) {
        String trimmed = reference.strip();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return null;
        }
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("data:")) {
            throw new ArtifactBundleRejectedException("data_address", reference);
        }
        if (isOutside(trimmed)) {
            throw new ArtifactBundleRejectedException("outside_address", reference);
        }
        String bare = trimmed.split("[?#]", 2)[0];
        if (bare.isEmpty()) {
            return null;
        }
        String decoded;
        try {
            // 주소의 경로 조각은 폼 인코딩이 아니라 + 를 그대로 둔다.
            decoded = URLDecoder.decode(bare.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new ArtifactBundleRejectedException("invalid_path", reference);
        }
        if (decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0) {
            throw new ArtifactBundleRejectedException("invalid_path", reference);
        }
        List<String> parts = new ArrayList<>();
        int slash = from.lastIndexOf('/');
        if (slash > 0) {
            parts.addAll(List.of(from.substring(0, slash).split("/")));
            parts.removeIf(String::isEmpty);
        }
        return joinInside(parts, decoded, reference);
    }


    /** 숫자 문자 참조와 자주 쓰는 이름 참조만 푼다. 모르는 이름은 그대로 둔다. */
    static String decodeEntities(String value) {
        return ENTITY.matcher(value).replaceAll(match -> Matcher.quoteReplacement(decodeEntity(match.group(1))));
    }


    /** {@code base} 조각들 뒤에 {@code relative} 를 이어 고른다. 폴더 위로 올라가면 거절한다. */
    private static String joinInside(List<String> parts, String relative, String reference) {
        for (String part : relative.split("/", -1)) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (parts.isEmpty()) {
                    throw new ArtifactBundleRejectedException("invalid_path", reference);
                }
                parts.removeLast();
                continue;
            }
            parts.add(part);
        }
        return parts.isEmpty() ? null : String.join("/", parts);
    }


    /** CSS 주소를 바꿀 때 주석과 주소 앞뒤의 글은 원문을 유지한다. */
    public static String rewriteCss(String css, BiFunction<String, Boolean, String> reference) {
        StringBuilder rewritten = new StringBuilder(css.length());
        Matcher token = CSS_TOKEN.matcher(css);
        int copied = 0;
        int depth = 0;
        int imageSetDepth = -1;
        boolean image = true;
        boolean imports = false;
        while (token.find()) {
            String escapedName = token.group("escapedName");
            if (escapedName != null
                && (escapedName.startsWith("@") || (token.end() < css.length() && css.charAt(token.end()) == '('))) {
                throw new ArtifactBundleRejectedException("invalid_css_reference", escapedName);
            }
            if (token.group("unsafe") != null) {
                throw new ArtifactBundleRejectedException("invalid_css_reference", token.group("unsafe"));
            }
            if (token.group("boundary") != null && depth == 0) {
                image = true;
                imports = false;
            } else if (token.group("importRule") != null || token.group("fontSource") != null) {
                imports = token.group("importRule") != null;
                image = false;
            } else if (token.group("imageSet") != null) {
                imageSetDepth = ++depth;
            } else if (token.group("open") != null) {
                depth++;
            } else if (token.group("close") != null && depth > 0) {
                if (depth == imageSetDepth) {
                    imageSetDepth = -1;
                }
                depth--;
            }
            String group = addressGroup(token, imports, depth == imageSetDepth);
            if (group == null) {
                continue;
            }
            String address = token.group(group);
            if (address.indexOf('\\') >= 0) {
                throw new ArtifactBundleRejectedException("invalid_css_reference", address);
            }
            String replacement = reference.apply(address, image);
            imports = false;
            if (replacement != null) {
                rewritten.append(css, copied, token.start(group)).append(replacement);
                copied = token.end(group);
            }
        }
        return rewritten.append(css, copied, css.length()).toString();
    }


    private static String addressGroup(Matcher token, boolean imports, boolean imageSet) {
        if (token.group("url") != null) {
            if (token.group("doubleUrl") != null) {
                return "doubleUrl";
            }
            return token.group("singleUrl") == null ? "bareUrl" : "singleUrl";
        }
        if (imports || imageSet) {
            if (token.group("doubleString") != null) {
                return "doubleString";
            }
            if (token.group("singleString") != null) {
                return "singleString";
            }
        }
        return null;
    }


    private static String rewriteAttributes(String name, String text, BiFunction<String, Boolean, String> reference) {
        Set<String> loading = LOADING_ATTRIBUTES.getOrDefault(name, Set.of());
        List<String[]> attributes = attributes(text);
        boolean loadingLink = name.equals("link") && isLoadingLink(attributes);
        StringBuilder rewritten = new StringBuilder(text.length());
        Matcher matcher = ATTRIBUTE.matcher(text);
        int copied = 0;
        for (String[] attribute : attributes) {
            matcher.find();
            String key = attribute[0];
            String value = attribute[1];
            String replacement = null;
            if (key.equals("style")) {
                String css = rewriteCss(value, reference);
                replacement = css.equals(value) ? null : css;
            } else if (key.equals("srcset") && loading.contains(key)) {
                String srcset = SRCSET_URL.matcher(value).replaceAll(match -> {
                    String candidate = match.group(1);
                    int end = candidate.length();
                    while (end > 0 && candidate.charAt(end - 1) == ',') {
                        end--;
                    }
                    String local = reference.apply(candidate.substring(0, end), true);
                    int start = match.start(1) - match.start();
                    return Matcher.quoteReplacement(local == null ? match.group()
                        : match.group().substring(0, start) + local + match.group().substring(start + end));
                });
                replacement = srcset.equals(value) ? null : srcset;
            } else if (loading.contains(key) || (loadingLink && key.equals("href"))
                || (name.equals("script") && key.equals("src")) || (name.equals("base") && key.equals("href"))
                || (name.equals("link") && key.equals("href") && isOutside(value)
                    && EXTERNAL_LINK_RELS.matcher(valueOf(attributes, "rel").toLowerCase(Locale.ROOT)).find())) {
                if ((name.equals("base") || name.equals("script")) && !isOutside(value)) {
                    continue;
                }
                replacement = reference.apply(value, isImageAttribute(name, key, attributes));
            }
            if (replacement != null) {
                rewritten.append(text, copied, matcher.start()).append(key).append("=\"")
                    .append(replacement.replace("&", "&amp;").replace("\"", "&quot;")).append('"');
                copied = matcher.end();
            }
        }
        return rewritten.append(text, copied, text.length()).toString();
    }


    private static boolean isImageAttribute(String name, String key, List<String[]> attributes) {
        return switch (name) {
            case "img", "image", "feimage" -> true;
            case "input" -> valueOf(attributes, "type").equalsIgnoreCase("image");
            case "link" -> {
                List<String> rels = linkRels(attributes);
                yield !rels.contains("stylesheet")
                    && (rels.stream().anyMatch(IMAGE_LINK_RELS::contains)
                        || (rels.contains("preload") && linkAs(attributes).equals("image")));
            }
            default -> key.equals("poster") || key.equals("background");
        };
    }


    private static boolean isOutside(String reference) {
        String trimmed = reference.strip();
        return trimmed.startsWith("/") || trimmed.startsWith("\\") || SCHEME.matcher(trimmed).find();
    }


    private static String collect(String from, String address, Set<String> found) {
        String path = resolve(from, address);
        if (path != null) {
            found.add(path);
        }
        return null;
    }


    private static boolean isLoadingLink(List<String[]> attributes) {
        List<String> rels = linkRels(attributes);
        String as = linkAs(attributes);
        return rels.contains("stylesheet") || rels.stream().anyMatch(IMAGE_LINK_RELS::contains)
            || (rels.contains("preload") && (as.equals("style") || as.equals("image")));
    }


    private static List<String> linkRels(List<String[]> attributes) {
        return List.of(valueOf(attributes, "rel").toLowerCase(Locale.ROOT).split("\\s+"));
    }


    private static String linkAs(List<String[]> attributes) {
        return valueOf(attributes, "as").toLowerCase(Locale.ROOT).strip();
    }


    private static String valueOf(List<String[]> attributes, String name) {
        return attributes.stream().filter(attribute -> attribute[0].equals(name)).map(attribute -> attribute[1])
            .findFirst().orElse("");
    }


    private static List<String[]> attributes(String text) {
        List<String[]> attributes = new ArrayList<>();
        Matcher matcher = ATTRIBUTE.matcher(text);
        while (matcher.find()) {
            String value = firstNonNull(matcher.group(2), matcher.group(3), matcher.group(4), "");
            attributes.add(new String[] {matcher.group(1).toLowerCase(Locale.ROOT), decodeEntities(value)});
        }
        return attributes;
    }


    private static String decodeEntity(String entity) {
        return switch (entity) {
            case "amp" -> "&";
            case "quot" -> "\"";
            case "apos" -> "'";
            case "lt" -> "<";
            case "gt" -> ">";
            case "colon" -> ":";
            default -> {
                boolean hex = entity.length() > 1 && (entity.charAt(1) == 'x' || entity.charAt(1) == 'X');
                int codePoint = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
                yield Character.isValidCodePoint(codePoint) ? new String(Character.toChars(codePoint)) : "\uFFFD";
            }
        };
    }


    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return "";
    }


    private static int indexOfIgnoreCase(String text, String word, int from) {
        for (int index = from; index <= text.length() - word.length(); index++) {
            if (text.regionMatches(true, index, word, 0, word.length())) {
                return index;
            }
        }
        return -1;
    }
}
