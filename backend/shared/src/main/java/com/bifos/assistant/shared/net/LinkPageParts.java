package com.bifos.assistant.shared.net;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 링크 사진 받기가 쓰는 작은 해석들이다. 페이지의 사진 후보 찾기, 주소 풀기, 사진 머리 바이트 확인을 한다.
 *
 * <p>HTML 파서 의존성을 더하지 않는다(설계 generated-image DECISION20). 사진 후보는 meta 태그와 JSON-LD 에만 있어 그 태그만 훑는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LinkPageParts {
    private static final String TWITTER_NAME = "twitter:image";
    /** 대표 사진 meta 의 이름이다. 앞의 것이 먼저다. */
    private static final List<String> PREVIEW_NAMES = List.of("og:image", "og:image:secure_url", TWITTER_NAME);
    /**
     * meta 태그 하나의 길이 상한이다. 정규식으로 태그를 찾지 않는다. 닫히지 않는 {@code <meta} 가 많은 페이지에서 정규식이 입력 길이의 제곱으로
     * 느려지고, 제한 시간이 지나도 {@code Matcher} 는 인터럽트를 보지 않아 받기 스레드를 붙잡는다.
     */
    static final int MAX_TAG_CHARS = 4096;
    /**
     * 상품 정보에서 읽는 사진 주소의 길이 상한이다. meta 와 달리 태그 길이 상한이 걸리지 않아, 두지 않으면 페이지만큼 긴 주소가 주소 검사의 정규식까지 간다.
     * fos-ctx 의 상품 사진 읽기({@code product_page_photos.py})와 같은 값이다.
     */
    static final int MAX_IMAGE_URL_CHARS = 2048;
    private static final Set<String> META_ATTRIBUTES = Set.of("property", "name", "content");
    private static final Set<String> TYPE_ATTRIBUTES = Set.of("type");
    private static final Set<String> BASE_ATTRIBUTES = Set.of("href");
    private static final Set<String> LINK_ATTRIBUTES = Set.of("rel", "href");
    private static final Set<String> PRODUCT_TYPES = Set.of("Product", "https://schema.org/Product", "http://schema.org/Product");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,6});");
    private static final Map<String, String> NAMED = Map.of(
        "amp", "&", "quot", "\"", "apos", "'", "lt", "<", "gt", ">", "nbsp", " ");
    /** 받는 사진 형식이다. 첨부 사진과 같고 이미지 서비스가 받는다. */
    public static final List<String> IMAGE_TYPES = List.of("image/png", "image/jpeg", "image/webp", "image/gif");


    /** 최상위 head의 이름과 링크만 읽는다. 본문, 주석, 실행하거나 숨겨 두는 태그 속의 선언은 쓰지 않는다. */
    public static SiteHead siteHead(String html) {
        boolean inHead = false;
        String name = null;
        String base = null;
        var icons = new ArrayList<String>();
        for (int at = html.startsWith("\ufeff") ? 1 : 0; at < html.length();) {
            int start = html.indexOf('<', at);
            if (start < 0 || !html.substring(at, start).isBlank()) {
                break;
            }
            if (html.startsWith("<!--", start)) {
                int close = html.indexOf("-->", start + 4);
                if (close < 0) {
                    break;
                }
                at = close + 3;
                continue;
            }
            int end = tagEnd(html, start + 1);
            if (end < 0) {
                break;
            }
            at = end + 1;
            String tag = html.substring(start + 1, end);
            int tagNameEnd = 0;
            while (tagNameEnd < tag.length() && !isTagBoundary(tag.charAt(tagNameEnd))) {
                tagNameEnd++;
            }
            String tagName = tag.substring(0, tagNameEnd).toLowerCase(Locale.ROOT);
            if (!inHead) {
                if ("head".equals(tagName)) {
                    inHead = true;
                } else if (!"html".equals(tagName) && !"!doctype".equals(tagName)) {
                    break;
                }
                continue;
            }
            if ("script".equals(tagName) || "style".equals(tagName) || "title".equals(tagName) || "noscript".equals(tagName)) {
                int close = rawTextEnd(html, at, tagName);
                if (close < 0) {
                    break;
                }
                at = close + 1;
                continue;
            }
            switch (tagName) {
                case "meta" -> {
                    Map<String, String> attributes = attributes(tag, tagNameEnd, META_ATTRIBUTES);
                    String property = decodeEntities(attributes.getOrDefault("property", attributes.getOrDefault("name", "")));
                    String content = attributes.get("content");
                    if (name == null && property.equalsIgnoreCase("og:site_name") && content != null && !content.isBlank()) {
                        name = decodeEntities(content).strip();
                    }
                }
                case "base" -> {
                    if (base == null) {
                        base = decoded(attributes(tag, tagNameEnd, BASE_ATTRIBUTES).get("href"));
                    }
                }
                case "link" -> {
                    Map<String, String> attributes = attributes(tag, tagNameEnd, LINK_ATTRIBUTES);
                    String rel = decodeEntities(attributes.getOrDefault("rel", "")).toLowerCase(Locale.ROOT);
                    String href = attributes.get("href");
                    if (href != null && List.of(rel.split("\\s+")).contains("icon")) {
                        icons.add(decodeEntities(href));
                    }
                }
                default -> {
                    return new SiteHead(name, base, List.copyOf(icons));
                }
            }
        }
        return new SiteHead(name, base, List.copyOf(icons));
    }


    private static int rawTextEnd(String html, int at, String name) {
        String closing = "</" + name;
        int start = html.indexOf('<', at);
        while (start >= 0) {
            int after = start + closing.length();
            if (after < html.length() && html.regionMatches(true, start, closing, 0, closing.length())
                && isTagBoundary(html.charAt(after))) {
                return tagEnd(html, after);
            }
            start = html.indexOf('<', start + 1);
        }
        return -1;
    }


    private static int tagEnd(String html, int start) {
        char quote = 0;
        int limit = Math.min(html.length(), start + MAX_TAG_CHARS);
        for (int i = start; i < limit; i++) {
            char character = html.charAt(i);
            if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                }
            } else if (character == '\'' || character == '"') {
                quote = character;
            } else if (character == '>') {
                return i;
            }
        }
        return -1;
    }


    /** 태그의 관심 속성만 읽는다. 값 없는 긴 이름과 따옴표 속은 다시 해석하지 않는다. */
    static Map<String, String> attributes(CharSequence tag, int from, Set<String> wanted) {
        Map<String, String> result = new LinkedHashMap<>();
        int maxName = wanted.stream().mapToInt(String::length).max().orElse(0);
        for (int at = from; at < tag.length();) {
            int start = at;
            while (at < tag.length() && attributeName(tag.charAt(at))) {
                at++;
            }
            if (start == at) {
                at++;
                continue;
            }
            int end = at;
            at = skipSpace(tag, at);
            if (at == tag.length() || tag.charAt(at) != '=') {
                continue;
            }
            at = skipSpace(tag, at + 1);
            if (at == tag.length()) {
                break;
            }
            char quote = tag.charAt(at);
            boolean quoted = quote == '\'' || quote == '"';
            int valueStart = quoted ? at + 1 : at;
            at = valueStart;
            while (at < tag.length() && (quoted ? tag.charAt(at) != quote
                : !Character.isWhitespace(tag.charAt(at)) && tag.charAt(at) != '>')) {
                at++;
            }
            if (end - start <= maxName) {
                String key = tag.subSequence(start, end).toString().toLowerCase(Locale.ROOT);
                if (wanted.contains(key)) {
                    result.putIfAbsent(key, tag.subSequence(valueStart, at).toString());
                }
            }
            if (quoted && at < tag.length()) {
                at++;
            }
        }
        return result;
    }


    private static boolean attributeName(char character) {
        return !Character.isWhitespace(character) && character != '=' && character != '/' && character != '<' && character != '>'
            && character != '\'' && character != '"';
    }


    private static int skipSpace(CharSequence tag, int at) {
        while (at < tag.length() && Character.isWhitespace(tag.charAt(at))) {
            at++;
        }
        return at;
    }


    private static String decoded(String value) {
        return value == null ? null : decodeEntities(value);
    }


    public record SiteHead(String name, String base, List<String> icons) {
    }


    /**
     * 페이지 글에서 사진 주소의 후보를 볼 차례대로 찾는다. 대표 사진 meta 다음에 상품 정보(JSON-LD {@code Product})의 사진이다.
     *
     * <p>meta 이름마다 첫 값 하나와 상품 사진 하나만 고르므로 후보는 많아야 넷이다. 같은 글은 앞의 자리로 한 번만 넣고, 없으면 빈 목록이다.
     */
    public static List<PreviewImage> previewImages(String html) {
        Map<String, String> found = previewMetas(html);
        Map<String, PreviewSource> images = new LinkedHashMap<>();
        for (String name : PREVIEW_NAMES) {
            if (found.containsKey(name)) {
                images.putIfAbsent(found.get(name), TWITTER_NAME.equals(name) ? PreviewSource.TWITTER : PreviewSource.OG);
            }
        }
        productImage(html).ifPresent(image -> images.putIfAbsent(image, PreviewSource.JSON_LD));
        return images.entrySet().stream().map(entry -> new PreviewImage(entry.getValue(), entry.getKey())).toList();
    }


    /** 페이지 글에 적힌 사진 후보 하나다. {@code address} 는 상대 주소일 수 있다. */
    public record PreviewImage(PreviewSource source, String address) {
    }


    /** 대표 사진 meta 의 이름마다 처음 나온 값이다. 엔티티는 푼다. */
    private static Map<String, String> previewMetas(String html) {
        Map<String, String> found = new HashMap<>();
        int from = 0;
        // 여기까지는 '>' 가 없다고 이미 본 자리다. 닫히지 않은 태그가 이어져도 같은 구간을 다시 훑지 않아 전체가 선형이다.
        int noCloseUntil = 0;
        while (true) {
            int start = indexOfTag(html, "<meta", from);
            if (start < 0) {
                return found;
            }
            int afterName = start + "<meta".length();
            from = afterName;
            if (afterName < html.length() && !isTagBoundary(html.charAt(afterName))) {
                continue;
            }
            // '>' 는 태그 길이 상한 안에서만 찾는다. 페이지 끝까지 찾으면 닫히지 않은 태그마다 끝까지 훑어 다시 제곱이 된다.
            int limit = start + MAX_TAG_CHARS;
            int end = indexWithin(html, '>', Math.max(afterName, noCloseUntil), limit);
            if (end < 0) {
                noCloseUntil = Math.max(noCloseUntil, Math.min(html.length(), limit));
                continue;
            }
            from = end + 1;
            Candidate candidate = candidate(html.substring(start, end + 1));
            if (candidate.name() != null && PREVIEW_NAMES.contains(candidate.name())
                && candidate.content() != null && !candidate.content().isBlank()) {
                found.putIfAbsent(candidate.name(), decodeEntities(candidate.content()).trim());
            }
        }
    }


    /** 페이지의 JSON-LD 를 앞에서부터 읽어 사진이 있는 첫 상품의 사진 주소를 찾는다. 읽지 못하는 JSON 은 그것만 건너뛴다. */
    private static Optional<String> productImage(String html) {
        int from = 0;
        while (true) {
            int start = indexOfTag(html, "<script", from);
            if (start < 0) {
                return Optional.empty();
            }
            int afterName = start + "<script".length();
            from = afterName;
            if (afterName < html.length() && !isTagBoundary(html.charAt(afterName))) {
                continue;
            }
            int open = tagEnd(html, afterName);
            if (open < 0) {
                // 이미 훑은 구간을 건너뛴다. 닫히지 않은 태그가 이어져도 전체가 선형이다.
                from = afterName + MAX_TAG_CHARS;
                continue;
            }
            int close = rawTextEnd(html, open + 1, "script");
            if (close < 0) {
                return Optional.empty();
            }
            from = close + 1;
            String type = attributes(html.substring(afterName, open), 0, TYPE_ATTRIBUTES).get("type");
            if ("application/ld+json".equals(mediaType(type))) {
                Optional<String> image = productImageOf(html.substring(open + 1, html.lastIndexOf('<', close)));
                if (image.isPresent()) {
                    return image;
                }
            }
        }
    }


    private static Optional<String> productImageOf(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JacksonException ignored) {
            // 깨진 상품 정보다. 다른 후보는 그대로 본다.
            return Optional.empty();
        }
        return items(root)
            .flatMap(item -> Stream.concat(Stream.of(item), items(item.path("@graph"))))
            .filter(item -> items(item.path("@type")).anyMatch(type -> type.isString() && PRODUCT_TYPES.contains(type.stringValue())))
            .map(product -> imageUrl(product.path("image")))
            .flatMap(Optional::stream)
            .findFirst();
    }


    /** JSON-LD 의 칸은 값 하나나 배열이다. */
    private static Stream<JsonNode> items(JsonNode node) {
        return node.isArray() ? node.valueStream() : Stream.of(node);
    }


    /** 상품의 {@code image} 는 주소 글, 주소를 {@code contentUrl} 이나 {@code url} 에 둔 객체, 그것들의 배열이다. 배열이면 첫 항목만 본다. 상한보다 긴 주소는 없는 것으로 본다. */
    private static Optional<String> imageUrl(JsonNode image) {
        JsonNode first = image.isArray() ? image.path(0) : image;
        Stream<JsonNode> urls = first.isObject() ? Stream.of(first.path("contentUrl"), first.path("url")) : Stream.of(first);
        return urls.filter(JsonNode::isString).map(url -> url.stringValue().trim())
            .filter(url -> !url.isEmpty() && url.length() <= MAX_IMAGE_URL_CHARS).findFirst();
    }


    /**
     * 원문에서 {@code <meta} 같은 여는 태그의 앞부분을 대소문자 없이 찾는다. 소문자 사본을 만들지 않는다. {@code İ}(U+0130)처럼 소문자로 바꾸면
     * 길이가 달라지는 글자가 앞에 있으면 사본의 위치로 원문을 잘라 태그가 어긋나기 때문이다.
     */
    private static int indexOfTag(String html, String opening, int from) {
        for (int i = from; i + opening.length() <= html.length(); i++) {
            if (html.charAt(i) == '<' && html.regionMatches(true, i, opening, 0, opening.length())) {
                return i;
            }
        }
        return -1;
    }


    private static int indexWithin(String text, char wanted, int from, int limit) {
        int stop = Math.min(text.length(), limit);
        for (int i = from; i < stop; i++) {
            if (text.charAt(i) == wanted) {
                return i;
            }
        }
        return -1;
    }


    private static boolean isTagBoundary(char character) {
        return Character.isWhitespace(character) || character == '>' || character == '/';
    }


    /** 길이 상한 안의 태그 하나에서 이름({@code property} 나 {@code name})과 {@code content} 를 읽는다. */
    private static Candidate candidate(String tag) {
        Map<String, String> attributes = attributes(tag, "<meta".length(), META_ATTRIBUTES);
        String name = attributes.entrySet().stream().filter(entry -> !"content".equals(entry.getKey()))
            .map(entry -> entry.getValue().trim().toLowerCase(Locale.ROOT)).findFirst().orElse(null);
        return new Candidate(name, attributes.get("content"));
    }


    private record Candidate(String name, String content) {
    }


    static String decodeEntities(String value) {
        Matcher matcher = ENTITY.matcher(value);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String body = matcher.group(1);
            String replacement;
            if (body.startsWith("#x") || body.startsWith("#X")) {
                replacement = codePoint(Integer.parseInt(body.substring(2), 16), matcher.group());
            } else if (body.startsWith("#")) {
                replacement = codePoint(Integer.parseInt(body.substring(1)), matcher.group());
            } else {
                replacement = NAMED.getOrDefault(body.toLowerCase(Locale.ROOT), matcher.group());
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }


    private static String codePoint(int value, String original) {
        return Character.isValidCodePoint(value) && value != 0 ? new String(Character.toChars(value)) : original;
    }


    /** 응답 머리의 형식이 받는 사진 형식이고 머리 바이트도 그 형식인가. */
    public static boolean matchesImage(String contentType, byte[] bytes) {
        return switch (contentType) {
            case "image/png" -> startsWith(bytes, new int[] {0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
            case "image/jpeg" -> startsWith(bytes, new int[] {0xff, 0xd8, 0xff});
            case "image/gif" -> startsWith(bytes, "GIF87a".chars().toArray()) || startsWith(bytes, "GIF89a".chars().toArray());
            case "image/webp" -> bytes.length >= 12
                && startsWith(bytes, "RIFF".chars().toArray())
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
            default -> false;
        };
    }


    /**
     * 응답 머리가 사진 형식을 다른 이름(예: {@code multipart/form-data}, {@code application/octet-stream})으로 적은 경우에 머리 바이트로 형식을
     * 정한다. 받는 네 형식만 판정하고, 머리 바이트로 알 수 없는 형식(SVG 등)은 빈 값이다.
     */
    public static Optional<String> sniffImageType(byte[] bytes) {
        return IMAGE_TYPES.stream().filter(type -> matchesImage(type, bytes)).findFirst();
    }


    private static boolean startsWith(byte[] bytes, int[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xff) != prefix[i]) {
                return false;
            }
        }
        return true;
    }


    public static String mediaType(String value) {
        return value == null ? "" : value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }
}
