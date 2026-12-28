package com.bifos.assistant.runtime.domain;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이름이 없어도 모양만으로 비밀이나 식별자로 보이는 값을 가린다. 알려진 접두사의 key, Bearer 와 JWT, 긴 16진수와 base64, UUID 다. 새 토큰 모양이나 길이
 * 규칙의 예외(GitHub 커밋 해시)가 생기면 이 파일을 고친다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SecretTokenShapes {
    /** 식별자를 번호표로 바꾸지 않고 남기라는 표식이다. 같은 객체인지로 견준다. */
    static final Map<String, String> KEEP_IDENTIFIERS = new LinkedHashMap<>();

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private static final Pattern JWT = Pattern.compile("(?<![A-Za-z0-9_-])([A-Za-z0-9_-]+)\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+(?![A-Za-z0-9_-])");

    /** 서비스가 정한 접두사로 비밀이라고 알 수 있는 key 다. 식별자로 선언한 칸에서도 가린다. */
    private static final String PREFIXED_SECRET = "(?i)(?:sk-|gh[pousr]_|github_pat_|xox[a-z]*-|AIza)[A-Za-z0-9_-]+";

    /** AWS 접근 key 다. 뒤에 비밀 key 가 이어 붙을 수 있어 {@link #TOKEN} 에서는 긴 글자 규칙이 전체를 먼저 가리게 맨 뒤에 둔다. */
    private static final String AWS_ACCESS_KEY = "(?-i:(?:AKIA|ASIA)[A-Z0-9]{16})(?![A-Za-z0-9])";

    /** 식별자 칸의 값이 알려진 접두사의 key 로 시작하는가. 값 중간의 {@code sk-} 같은 글자는 식별자의 일부다. */
    static final Pattern PREFIXED = Pattern.compile("^(?:" + PREFIXED_SECRET + "|" + AWS_ACCESS_KEY + ")");

    private static final Pattern TOKEN = Pattern.compile("(?i)Bearer\\s+[^\\s\"'`,;<>}\\]]+"
        + "|" + PREFIXED_SECRET
        + "|(?<![A-Za-z0-9])[A-Fa-f0-9]{32,}(?![A-Za-z0-9])"
        + "|(?<![A-Za-z0-9_+/=-])[A-Za-z0-9+/]{32,}={0,2}(?![A-Za-z0-9_+/=-])"
        + "|(?<![A-Za-z0-9_+/=-])[A-Za-z0-9_-]{32,}={0,2}(?![A-Za-z0-9_+/=-])"
        + "|" + AWS_ACCESS_KEY);

    /** 알려진 접두사가 낱말의 처음에 오고 실제 key 만큼 긴 것이다. 「task-knowledge」 안의 {@code sk-} 는 걸리지 않는다. */
    private static final Pattern KNOWN_TOKEN = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{16,}"
        + "|(?<![A-Za-z0-9_-])(?:sk-|gh[pousr]_|github_pat_|xox[a-z]*-|AIza)[A-Za-z0-9_-]{16,}"
        + "|(?<![A-Za-z0-9])[A-Fa-f0-9]{32,}(?![A-Za-z0-9])"
        + "|(?<![A-Za-z0-9])" + AWS_ACCESS_KEY);

    private static final Pattern LONG_TOKEN = Pattern.compile("[A-Za-z0-9_+/-]{32,}");

    /** 경로와 이어 쓴 이름을 조각으로 나누는 글자다. */
    private static final Pattern SEPARATOR = Pattern.compile("[/+_-]");

    /** {@code Sha256} 처럼 숫자가 든 이름이 아니라 토큰으로 볼 조각의 길이다. */
    private static final int TOKEN_PART_MIN = 16;

    /** 이름은 숫자가 한 곳에 모이고 토큰은 흩어진다. */
    private static final Pattern SCATTERED_DIGITS = Pattern.compile("\\d[^\\d]+\\d");

    private static final Pattern WEB_URL = Pattern.compile("(?i)(?<![\\w/:?&=%@#.+-])https?://[^\\s<>\"'`「」]+");

    private static final Pattern GITHUB_PATH = Pattern.compile(
        "(?i)https?://(?:github\\.com|raw\\.githubusercontent\\.com|gist\\.github\\.com|api\\.github\\.com)(/[^?#\\\\()]*)(?=[?#]|\\)*$)");

    private static final Pattern COMMIT_SEGMENT = Pattern.compile("(?<=/)(?:[A-Fa-f0-9]{40}|[A-Fa-f0-9]{64})(?=/|$)");


    /**
     * 글에 토큰 모양이 있는가. 저장을 거절할 때 쓴다. 가릴 때보다 좁게 보아 도구 이름, 파일 경로, 하이픈으로 이은 식별자와 UUID 는 걸리지 않는다. 접두사가 없는
     * 긴 글자는 구분 글자로 나눈 조각 하나가 길고 그 안에 대문자와 소문자, 흩어진 숫자가 섞인 것만 보고, 웹 주소의 경로에서는 보지 않는다.
     */
    public static boolean present(String text) {
        String withoutCommits = maskGithubCommitHashes(text);
        if (KNOWN_TOKEN.matcher(withoutCommits).find() || JWT.matcher(text).results().anyMatch(match -> hasJwtHeader(match.group(1)))) {
            return true;
        }
        String withoutPaths = WEB_URL.matcher(withoutCommits).replaceAll(url -> Matcher.quoteReplacement(url.group().replaceFirst("^[^?#]*", " ")));
        return LONG_TOKEN.matcher(withoutPaths).results().map(MatchResult::group).flatMap(SEPARATOR::splitAsStream).anyMatch(SecretTokenShapes::mixed);
    }


    private static boolean mixed(String value) {
        return value.length() >= TOKEN_PART_MIN && SCATTERED_DIGITS.matcher(value).find() && value.chars().anyMatch(Character::isUpperCase)
            && value.chars().anyMatch(Character::isLowerCase);
    }


    static String redactText(String text, Map<String, String> identifiers) {
        // UUID 를 가리거나 글을 나누기 전에 원문에서 URL 경계를 확인한다.
        String tokenInput = maskGithubCommitHashes(text);
        if (identifiers == KEEP_IDENTIFIERS) {
            // UUID 는 긴 토큰 모양에도 걸린다. UUID 사이의 글에서만 토큰을 가린다.
            StringBuilder kept = new StringBuilder();
            Matcher uuids = UUID.matcher(text);
            int from = 0;
            while (uuids.find()) {
                kept.append(redactTokens(text.substring(from, uuids.start()), tokenInput.substring(from, uuids.start())))
                    .append(uuids.group());
                from = uuids.end();
            }
            return kept.append(redactTokens(text.substring(from), tokenInput.substring(from))).toString();
        }
        String withoutUuids = redactUuids(text, identifiers);
        String maskedWithoutUuids = text.equals(tokenInput) ? withoutUuids : redactUuids(tokenInput, identifiers);
        return redactTokens(withoutUuids, maskedWithoutUuids);
    }


    private static String redactUuids(String text, Map<String, String> identifiers) {
        return UUID.matcher(text).replaceAll(match -> {
            String key = match.group().toLowerCase(Locale.ROOT);
            String label = identifiers.computeIfAbsent(key, ignored -> "[항목 " + (identifiers.size() + 1) + "]");
            return Matcher.quoteReplacement(label);
        });
    }


    private static boolean hasJwtHeader(String encodedHeader) {
        try {
            JsonNode header = MAPPER.readTree(Base64.getUrlDecoder().decode(encodedHeader));
            return header != null && header.isObject() && header.has("alg");
        } catch (IllegalArgumentException | JacksonException ex) {
            // 도메인과 날짜를 JWT로 오인하지 않는다.
            return false;
        }
    }


    private static String maskGithubCommitHashes(String text) {
        StringBuilder tokenInput = new StringBuilder(text);
        Matcher urls = WEB_URL.matcher(text);
        while (urls.find()) {
            Matcher path = GITHUB_PATH.matcher(urls.group());
            if (!path.lookingAt()) {
                continue;
            }
            Matcher commits = COMMIT_SEGMENT.matcher(path.group(1));
            while (commits.find()) {
                int start = urls.start() + path.start(1) + commits.start();
                int end = start + commits.group().length();
                // 길이 규칙에서만 해시를 빼고, Bearer 검사와 결과를 자르는 위치는 유지한다.
                tokenInput.replace(start, end, "!".repeat(end - start));
            }
        }
        return tokenInput.toString();
    }


    private static String redactTokens(String text, String tokenInput) {
        StringBuilder masked = new StringBuilder(tokenInput);
        String original = JWT.matcher(text).replaceAll(match -> {
            if (!hasJwtHeader(match.group(1))) {
                return Matcher.quoteReplacement(match.group());
            }
            // 원문에서 판정한 JWT 를 같은 범위에서 치환해 두 글의 토큰 위치를 맞춘다.
            int offset = masked.length() - text.length();
            masked.replace(match.start() + offset, match.end() + offset, ToolDetailRedactor.HIDDEN);
            return ToolDetailRedactor.HIDDEN;
        });
        Matcher tokens = TOKEN.matcher(masked);
        StringBuilder result = new StringBuilder();
        int from = 0;
        while (tokens.find()) {
            result.append(original, from, tokens.start()).append(ToolDetailRedactor.HIDDEN);
            from = tokens.end();
        }
        return result.append(original, from, original.length()).toString();
    }
}
