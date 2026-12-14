package com.bifos.assistant.runtime.domain;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 도구 설명을 외부로 중계하거나 저장하기 전에 비밀값과 식별자를 제거한다. */
public final class ToolDetailRedactor {
    /** 가린 뒤 중계하고 저장하는 도구 내용의 글자 상한이다. 실행 사건의 {@code detail} 열 길이와 같다. */
    public static final int DETAIL_LIMIT = 500;

    /** 실패한 도구의 오류 요약 글자 상한이다(스펙 run-trace REQ2). 가린 뒤에 자른다. */
    public static final int ERROR_LIMIT = 200;

    private static final String HIDDEN = "[가림]";

    /** 커넥터 도구의 내용을 통째로 가린 자리에 남기는 글이다. */
    private static final String CONNECTOR_HIDDEN = "[연결 도구 내용 가림]";

    /** 실패했는데 Hermes 가 오류 글을 넘기지 않은 도구의 오류 요약이다. 가려서 빈 요약과 구분한다. */
    public static final String ERROR_EMPTY = "[오류 글 없음]";

    /** 플러그인 도구의 오류 글을 가린 자리의 요약이다. */
    public static final String CONNECTOR_ERROR_HIDDEN = "[연결 도구 오류 글 가림]";

    /** 실행 기록에 내용을 남기지 않는 도구({@link WithheldToolContent})의 오류 글을 가린 자리의 요약이다. */
    public static final String WITHHELD_ERROR_HIDDEN = "[기록하지 않는 도구의 오류 글 가림]";

    /** 실행 기록에 내용을 남기지 않는 도구({@link WithheldToolContent})의 실패한 인자를 가린 자리의 글이다. */
    public static final String WITHHELD_ARGUMENTS_HIDDEN = "[기록하지 않는 도구의 인자 가림]";

    /** 실패한 도구 호출의 가린 인자 글자 상한이다. 원인을 보려면 {@link #DETAIL_LIMIT} 보다 길어야 해 따로 둔다. */
    public static final int FAILED_ARGUMENTS_LIMIT = 2_000;

    /** 식별자를 번호표로 바꾸지 않고 남기라는 표식이다. 같은 객체인지로 견준다. */
    private static final Map<String, String> KEEP_IDENTIFIERS = new LinkedHashMap<>();

    private static final int INPUT_LIMIT = 65_536;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    /** 대시보드 plugin 의 {@code SECRET_ARGUMENT_NAMES} 와 같다. 한쪽을 바꾸면 다른 쪽도 바꾼다. */
    private static final Set<String> SECRET_KEYS = Set.of(
        "token",
        "secret",
        "password",
        "passwd",
        "apikey",
        "authorization",
        "cookie",
        "credential",
        "credentials",
        "privatekey",
        "accesskey",
        "clientsecret");

    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern JWT = Pattern.compile("(?<![A-Za-z0-9_-])([A-Za-z0-9_-]+)\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+(?![A-Za-z0-9_-])");
    /** 서비스가 정한 접두사로 비밀이라고 알 수 있는 key 다. 식별자로 선언한 칸에서도 가린다(ADR-089). */
    private static final String PREFIXED_SECRET = "(?i)(?:sk-|gh[pousr]_|github_pat_|xox[a-z]*-|AIza)[A-Za-z0-9_-]+";

    /** 식별자 칸의 값이 알려진 접두사의 key 로 시작하는가. 값 중간의 {@code sk-} 같은 글자는 식별자의 일부다. */
    private static final Pattern PREFIXED = Pattern.compile("^" + PREFIXED_SECRET);

    private static final Pattern WEB_URL = Pattern.compile("(?i)(?<![\\w/:?&=%@#.+-])https?://[^\\s<>\"'`「」]+");
    private static final Pattern GITHUB_PATH = Pattern.compile(
        "(?i)https?://(?:github\\.com|raw\\.githubusercontent\\.com|gist\\.github\\.com|api\\.github\\.com)(/[^?#\\\\()]*)(?=[?#]|\\)*$)");
    private static final Pattern COMMIT_SEGMENT = Pattern.compile("(?<=/)(?:[A-Fa-f0-9]{40}|[A-Fa-f0-9]{64})(?=/|$)");

    private static final Pattern TOKEN = Pattern.compile("(?i)Bearer\\s+[^\\s\"'`,;<>}\\]]+"
        + "|" + PREFIXED_SECRET
        + "|(?<![A-Za-z0-9])[A-Fa-f0-9]{32,}(?![A-Za-z0-9])"
        + "|(?<![A-Za-z0-9_+/=-])[A-Za-z0-9+/]{32,}={0,2}(?![A-Za-z0-9_+/=-])"
        + "|(?<![A-Za-z0-9_+/=-])[A-Za-z0-9_-]{32,}={0,2}(?![A-Za-z0-9_+/=-])");
    private static final Pattern ASSIGNMENT = Pattern.compile("(?i)([\"']?[A-Za-z][A-Za-z0-9_-]*[\"']?\\s*[:=]\\s*)"
        + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^\\s,;}&]+)");
    /** 식별자로 선언한 칸에서 길이 규칙을 면제받는 값의 모양이다(ADR-089). */
    private static final Pattern IDENTIFIER_VALUE = Pattern.compile("[A-Za-z0-9_-]{1,256}");

    private static final Pattern AUTH_HEADER = Pattern.compile("(?im)\\b(authorization|cookie)\\s*[:=]\\s*[^\\r\\n]+");

    /**
     * 실패한 인자에서 칸 이름에 들어 있으면 값을 통째로 가리는 조각이다. {@link #SECRET_KEYS} 보다 넓다. 실패한 인자는 원인을 보려고 남기는 것이라
     * 덜 가려 비밀이 남는 것보다 더 가려 단서를 잃는 편을 고른다. 대시보드 plugin 의 {@code SECRET_ARGUMENT_NAMES} 에 든 이름은 이 조각이나
     * {@link #SECRET_KEYS} 에 모두 걸린다.
     */
    private static final List<String> FAILED_SECRET_FRAGMENTS = List.of(
        "pass", "pwd", "secret", "token", "cookie", "apikey", "credential", "account", "acct", "계좌", "card", "카드");

    /** 실패한 인자에서 칸 이름의 낱말 하나가 이 모양이면 값을 가린다. {@code pin}, {@code otp} 는 짧아 다른 낱말 안에 든 것은 보지 않는다. */
    private static final Pattern FAILED_SECRET_WORD = Pattern.compile("(?:pin|otp|totp|hotp)(?:code|number|num|no)?");

    /** 칸 이름을 낱말로 나눈다. 밑줄, 하이픈, 숫자 아닌 기호와 camelCase 경계에서 나눈다. */
    private static final Pattern KEY_WORD_BOUNDARY = Pattern.compile("[^\\p{L}\\p{N}]+|(?<=\\p{Ll})(?=\\p{Lu})");

    /** 글 속 「계좌」 낱말 뒤의 숫자열이다. 붙여 쓴 계좌번호는 모양만으로 알 수 없어 앞 낱말로 찾는다. */
    private static final Pattern ACCOUNT_AFTER_WORD = Pattern.compile("(계좌[^0-9\"\\\\\\n]{0,10}?)\\d[\\d -]{4,}\\d");

    /** 주소 질의의 이름과 값이다. 값은 다음 {@code &}, {@code #}, 공백, 따옴표에서 끝난다. */
    private static final Pattern QUERY_PARAMETER = Pattern.compile("([?&;])([A-Za-z0-9_.-]+)=([^&#\\s\"'\\\\]*)");

    /** {@code curl -u 사용자:값} 의 사용자와 값이다. 같은 명령 안에서만 찾는다. */
    private static final Pattern CURL_USER = Pattern.compile(
        "(\\bcurl\\b[^\"\\n|;&]*?\\s(?:-u|--user)(?:\\s+|=))(?:'[^']*'|[^\\s\"\\\\]+)");

    /** MySQL 계열 명령의 {@code -p값} 이다. {@code -p} 뒤에 붙여 쓴 값만 가린다. 띄어 쓴 {@code -p} 는 값을 묻는 뜻이다. */
    private static final Pattern MYSQL_PASSWORD = Pattern.compile(
        "(\\b(?:mysql|mysqldump|mysqladmin|mariadb)\\b[^\"\\n|;&]*?\\s-p)(?:'[^']*'|[^\\s\"\\\\]+)");


    static String redact(String detail, boolean connectorManaged) {
        return redact(detail, connectorManaged, new LinkedHashMap<>());
    }


    /**
     * 옛 커넥터 에이전트의 실행이면 모두 가리고 아니면 비밀값과 식별자만 가린다. 도구 이름을 모르는 자리가 쓴다.
     *
     * <p>이미 적용된 Java 마이그레이션이 이 메서드를 부른다. 모양을 바꾸지 않는다.
     */
    public static String redact(String detail, boolean connectorManaged, Map<String, String> identifiers) {
        return redact(detail, null, connectorManaged ? ToolDetailScope.ALL : ToolDetailScope.NONE, identifiers);
    }


    /**
     * 번호표는 실행 하나 동안만 메모리에 두고 저장하거나 다른 실행과 공유하지 않는다.
     *
     * @param toolName 그 사건의 도구 등록 이름. 모르면 null
     * @param scope 내용을 통째로 가릴 도구의 범위
     */
    public static String redact(
        String detail, String toolName, ToolDetailScope scope, Map<String, String> identifiers) {
        return redact(detail, toolName, scope, identifiers, false);
    }


    /** 커넥터 호출 뒤 일반 도구는 원문 대신 받은 내용의 길이만 남긴다. 이름은 사건의 별도 칸에 있다. */
    public static String redact(
        String detail,
        String toolName,
        ToolDetailScope scope,
        Map<String, String> identifiers,
        boolean afterConnector) {
        if (detail == null) {
            return null;
        }
        if (scope.hides(toolName)) {
            return CONNECTOR_HIDDEN;
        }
        if (afterConnector) {
            // 빈 내용에 길이 문구를 붙이면 「0자」 만 보여 무엇을 가렸는지 헷갈린다(스펙 run-trace REQ12).
            return detail.isEmpty() ? null : "[도구 내용 가림: " + detail.length() + "자]";
        }
        if (detail.length() > INPUT_LIMIT) {
            return "[긴 도구 내용 가림]";
        }
        return truncate(redactContent(detail, identifiers), DETAIL_LIMIT);
    }


    /**
     * 실패한 도구의 오류 글을 가린 뒤 {@link #ERROR_LIMIT} 로 자른다. 실패한 도구의 요약은 비우지 않는다.
     *
     * <p>플러그인 도구와 플러그인 호출 뒤의 도구는 외부 서비스의 글이 실릴 수 있어 원문 대신 가린 까닭을 남긴다. 플러그인 호출 뒤의 도구는
     * 받은 글의 길이도 남긴다. 실행 기록에 내용을 남기지 않는 도구({@link WithheldToolContent})도 원문 대신 까닭만 남긴다. 오류 글이
     * 없으면 {@link #ERROR_EMPTY} 다. 실행 기록을 보는 사람이 가려서 빈 것과 원래 없던 것을 구분하게 하려는 것이다. 오류 종류는 부르는
     * 쪽이 따로 남긴다. 자르기 전에 가려야 경계에 걸친 비밀값 조각이 토큰 모양 검사를 피하지 못한다(스펙 run-trace DECISION13). 번호표는
     * 이 글 하나 안에서만 매긴다.
     *
     * @param toolName 그 도구의 등록 이름. 모르면 null
     */
    public static String redactError(String message, String toolName, ToolDetailScope scope, boolean afterConnector) {
        if (scope.hides(toolName)) {
            return CONNECTOR_ERROR_HIDDEN;
        }
        if (WithheldToolContent.withholdsErrorText(toolName)) {
            return WITHHELD_ERROR_HIDDEN;
        }
        if (message == null || message.isBlank()) {
            return ERROR_EMPTY;
        }
        if (afterConnector) {
            return "[플러그인 호출 뒤 오류 글 가림: " + message.strip().length() + "자]";
        }
        if (message.length() > INPUT_LIMIT) {
            return "[긴 도구 내용 가림]";
        }
        return truncate(redactContent(message.strip(), new LinkedHashMap<>()), ERROR_LIMIT);
    }


    /**
     * 실패한 도구 호출의 인자를 가린 뒤 {@link #FAILED_ARGUMENTS_LIMIT} 로 자른다. 성공한 호출에는 부르지 않는다.
     *
     * <p>원인을 실행 기록만으로 보려고 남긴다(docs/features/agent/run-trace/design.md 「실패한 호출의 인자」). 플러그인 도구와 플러그인 호출 뒤의
     * 도구도 통째로 가리지 않고 같은 규칙을 건다. 비밀 이름의 칸, 토큰 모양, UUID 식별자를 가리고, 개인 식별 값 형식({@link PersonalDataPatterns})도
     * 가린다. 칸 이름은 다른 경로보다 넓게 본다({@link #FAILED_SECRET_FRAGMENTS}). 계좌와 카드 칸도 통째로 가린다. 글 속 「계좌」 뒤 숫자열, 주소
     * 질의의 비밀 이름 값, {@code curl -u} 와 {@code mysql -p} 의 값도 가린다. 실행 기록에 내용을 남기지 않는 도구({@link WithheldToolContent})는 인자에 로그인 값, 간편인증 본인 정보, 기억할 사실이 실려 원문 대신
     * 까닭만 남긴다. 자르기 전에 가린다. 번호표는 이 글 하나 안에서만 매긴다.
     *
     * @param argsJson plugin 이 보낸 인자의 JSON 글. 없으면 null
     * @param toolName 그 도구의 등록 이름. 모르면 null
     * @return 가린 인자. 인자가 없으면 null
     */
    public static String redactFailedArguments(String argsJson, String toolName) {
        if (argsJson == null || argsJson.isBlank()) {
            return null;
        }
        if (WithheldToolContent.withholdsErrorText(toolName)) {
            return WITHHELD_ARGUMENTS_HIDDEN;
        }
        if (argsJson.length() > INPUT_LIMIT) {
            return "[긴 도구 내용 가림]";
        }
        String redacted = redactContent(argsJson, new LinkedHashMap<>(), ToolDetailRedactor::isFailedSecretKey);
        return truncate(maskCommandSecrets(PersonalDataPatterns.mask(redacted)), FAILED_ARGUMENTS_LIMIT);
    }


    /** 실패한 인자의 칸 이름이 값을 가릴 이름인가. 기본 규칙에 더해 넓은 조각과 짧은 낱말을 본다. */
    static boolean isFailedSecretKey(String key) {
        if (isSecretKey(key)) {
            return true;
        }
        String normalized = key.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
        if (FAILED_SECRET_FRAGMENTS.stream().anyMatch(normalized::contains)) {
            return true;
        }
        for (String word : KEY_WORD_BOUNDARY.split(key)) {
            if (FAILED_SECRET_WORD.matcher(word.toLowerCase(Locale.ROOT)).matches()) {
                return true;
            }
        }
        return false;
    }


    /** JSON 으로 다시 쓴 실패 인자 글에서 글 속 계좌번호, 주소 질의의 비밀 값, 셸 명령의 비밀번호를 가린다. 따옴표 밖으로 넘지 않는다. */
    private static String maskCommandSecrets(String text) {
        String masked = ACCOUNT_AFTER_WORD.matcher(text).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + HIDDEN));
        masked = QUERY_PARAMETER.matcher(masked).replaceAll(match -> Matcher.quoteReplacement(
            isFailedSecretKey(match.group(2)) && !match.group(3).isEmpty()
                ? match.group(1) + match.group(2) + "=" + HIDDEN
                : match.group()));
        masked = CURL_USER.matcher(masked).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + HIDDEN));
        return MYSQL_PASSWORD.matcher(masked).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + HIDDEN));
    }


    private static String truncate(String redacted, int limit) {
        if (redacted.length() <= limit) {
            return redacted;
        }
        int end = limit - 1;
        if (Character.isHighSurrogate(redacted.charAt(end - 1))) {
            end--;
        }
        return redacted.substring(0, end) + "…";
    }


    /**
     * 사용자가 승인하기 전에 읽는 도구 인자에서 비밀값과 식별자를 가린다.
     *
     * <p>사용자는 이 글을 읽고 승인하므로 길이로 자르지 않는다. 인자의 크기는 정책 판정이 이미 제한한다. UUID 는
     * 가리지 않는다. 무엇을 고치거나 지우는지 가리키는 값이라, 가리면 서로 다른 대상의 요청이 같게 보인다. 이 글은
     * 주인만 읽는다.
     */
    public static String redactArguments(String argsJson) {
        return redactArguments(argsJson, Set.of());
    }


    /**
     * {@link #redactArguments(String)} 와 같고, 커넥터가 식별자로 선언한 맨 위 칸의 값은 길이와 모양으로 가리지
     * 않는다(ADR-089).
     *
     * <p>그 칸의 값이 문자열이거나 문자열 배열이고 문자열마다 영숫자와 {@code _}, {@code -} 로 256자까지일 때만
     * 면제한다. 알려진 접두사의 key 는 그 칸에서도 가린다. 비밀 키 이름의 칸은 선언과 상관없이 가린다.
     *
     * @param identifiers 그 도구가 식별자로 선언한 인자 이름
     */
    public static String redactArguments(String argsJson, Set<String> identifiers) {
        return argsJson == null ? null : redactArgumentsContent(argsJson, identifiers);
    }


    /**
     * {@link #redactArguments} 가 그 인자에서 무엇이든 가리는가.
     *
     * <p>가린 글은 JSON 을 다시 직렬화한 것이라 공백과 숫자 표기가 원문과 다를 수 있다. 원문을 같은 방법으로 한 번
     * 다시 직렬화한 것과 견줘, 가린 것이 없는 인자가 모양 차이만으로 참이 되지 않게 한다. JSON 으로 읽히지 않는
     * 원문은 통째로 가려지므로 참이다.
     */
    public static boolean hidesArguments(String argsJson) {
        return hidesArguments(argsJson, Set.of());
    }


    /**
     * {@link #redactArguments(String, Set)} 가 그 인자에서 무엇이든 가리는가.
     *
     * @param identifiers 그 도구가 식별자로 선언한 인자 이름
     */
    public static boolean hidesArguments(String argsJson, Set<String> identifiers) {
        if (argsJson == null) {
            return false;
        }
        String redacted = redactArgumentsContent(argsJson, identifiers);
        String stripped = argsJson.stripLeading();
        if (!stripped.startsWith("{") && !stripped.startsWith("[")) {
            return !argsJson.equals(redacted);
        }
        try {
            return !MAPPER.writeValueAsString(MAPPER.readTree(argsJson)).equals(redacted);
        } catch (JacksonException ex) {
            return true;
        }
    }


    /** 승인 카드의 인자를 가린다. 식별자 선언은 맨 위 객체의 칸에만 쓴다. */
    private static String redactArgumentsContent(String argsJson, Set<String> declared) {
        if (declared.isEmpty()) {
            return redactContent(argsJson, KEEP_IDENTIFIERS);
        }
        String stripped = argsJson.stripLeading();
        if (!stripped.startsWith("{")) {
            return redactContent(argsJson, KEEP_IDENTIFIERS);
        }
        try {
            JsonNode node = MAPPER.readTree(argsJson);
            if (!node.isObject()) {
                return redactContent(argsJson, KEEP_IDENTIFIERS);
            }
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                String key = entry.getKey();
                JsonNode value = entry.getValue();
                JsonNode redacted = declared.contains(key) && !isSecretKey(key) && identifierValue(value)
                    ? redactIdentifier(value)
                    : isSecretKey(key)
                        ? MAPPER.getNodeFactory().stringNode(HIDDEN)
                        : redactJson(value, KEEP_IDENTIFIERS);
                result.set(redactText(key, KEEP_IDENTIFIERS), redacted);
            });
            return MAPPER.writeValueAsString(result);
        } catch (JacksonException ex) {
            // 손상된 JSON은 값 전체를 가린다. 파싱 예외와 원문은 저장하거나 기록하지 않는다.
            return HIDDEN;
        }
    }


    /** 식별자 칸의 값이 면제받는 모양인가. 문자열이거나, 비지 않은 문자열 배열이고 문자열마다 식별자 모양이다. */
    private static boolean identifierValue(JsonNode value) {
        if (value.isString()) {
            return IDENTIFIER_VALUE.matcher(value.asString()).matches();
        }
        if (!value.isArray() || value.isEmpty()) {
            return false;
        }
        for (JsonNode item : value) {
            if (!item.isString() || !IDENTIFIER_VALUE.matcher(item.asString()).matches()) {
                return false;
            }
        }
        return true;
    }


    /** 식별자 모양의 값에서 알려진 접두사의 key 만 가린다. */
    private static JsonNode redactIdentifier(JsonNode value) {
        if (value.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            value.forEach(item -> result.add(redactIdentifier(item)));
            return result;
        }
        return PREFIXED.matcher(value.asString()).find()
            ? MAPPER.getNodeFactory().stringNode(HIDDEN)
            : value;
    }


    /**
     * JSON 으로 읽지 않는 글 하나에 비밀값 규칙만 건다. 맡은 에이전트의 보고처럼 대괄호로 시작해도 JSON 이 아닌 글에 쓴다.
     * UUID 는 바꾸지 않는다.
     */
    public static String redactPlain(String text) {
        return text == null ? null : redactAssignments(redactText(text, KEEP_IDENTIFIERS));
    }


    /**
     * 글에 비밀 이름이 붙은 값({@code token=...}, {@code Authorization: ...})이 있는가. 길이 규칙은 보지 않는다. 주소의 질의는 {@code ?}, {@code &},
     * {@code #} 에서 나눠 본다.
     */
    public static boolean namesSecret(String text) {
        if (text == null) {
            return false;
        }
        String spaced = text.replaceAll("[?&#]", " ");
        return !redactAssignments(spaced).equals(spaced);
    }


    private static String redactContent(String detail, Map<String, String> identifiers) {
        return redactContent(detail, identifiers, ToolDetailRedactor::isSecretKey);
    }


    private static String redactContent(String detail, Map<String, String> identifiers, Predicate<String> secretKey) {
        String stripped = detail.stripLeading();
        if (stripped.startsWith("{") || stripped.startsWith("[")) {
            try {
                return MAPPER.writeValueAsString(redactJson(MAPPER.readTree(detail), identifiers, secretKey));
            } catch (JacksonException ex) {
                // 손상된 JSON은 값 전체를 가린다. 파싱 예외와 원문은 저장하거나 기록하지 않는다.
                return HIDDEN;
            }
        }
        return redactAssignments(redactText(detail, identifiers), secretKey);
    }


    private static JsonNode redactJson(JsonNode node, Map<String, String> identifiers) {
        return redactJson(node, identifiers, ToolDetailRedactor::isSecretKey);
    }


    private static JsonNode redactJson(JsonNode node, Map<String, String> identifiers, Predicate<String> secretKey) {
        if (node.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(entry -> {
                JsonNode value = secretKey.test(entry.getKey())
                    ? MAPPER.getNodeFactory().stringNode(HIDDEN)
                    : redactJson(entry.getValue(), identifiers, secretKey);
                result.set(redactText(entry.getKey(), identifiers), value);
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = MAPPER.createArrayNode();
            node.forEach(value -> result.add(redactJson(value, identifiers, secretKey)));
            return result;
        }
        if (node.isString()) {
            return MAPPER.getNodeFactory().stringNode(redactAssignments(redactText(node.asText(), identifiers), secretKey));
        }
        return node;
    }


    private static boolean isSecretKey(String key) {
        String normalized = key.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
        return SECRET_KEYS.contains(normalized)
            || normalized.endsWith("token")
            || normalized.endsWith("secret")
            || normalized.endsWith("password")
            || normalized.endsWith("privatekey");
    }


    private static String redactAssignments(String text) {
        return redactAssignments(text, ToolDetailRedactor::isSecretKey);
    }


    private static String redactAssignments(String text, Predicate<String> secretKey) {
        text = AUTH_HEADER.matcher(text).replaceAll(match -> match.group(1) + ": " + HIDDEN);
        Matcher matcher = ASSIGNMENT.matcher(text);
        while (matcher.find()) {
            String key = matcher.group(1).replaceAll("[\"'\\s:=]", "");
            String value = matcher.group(2);
            boolean structuredValue = value.startsWith("{") || value.startsWith("[");
            boolean alreadyHidden = HIDDEN.equals(value);
            if (secretKey.test(key) && structuredValue && !alreadyHidden) {
                return HIDDEN;
            }
        }
        matcher.reset();
        return matcher.replaceAll(match -> {
            String prefix = match.group(1);
            String key = prefix.replaceAll("[\"'\\s:=]", "");
            return Matcher.quoteReplacement(secretKey.test(key) ? prefix + HIDDEN : match.group());
        });
    }


    private static String redactText(String text, Map<String, String> identifiers) {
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
            masked.replace(match.start() + offset, match.end() + offset, HIDDEN);
            return HIDDEN;
        });
        Matcher tokens = TOKEN.matcher(masked);
        StringBuilder result = new StringBuilder();
        int from = 0;
        while (tokens.find()) {
            result.append(original, from, tokens.start()).append(HIDDEN);
            from = tokens.end();
        }
        return result.append(original, from, original.length()).toString();
    }
}
