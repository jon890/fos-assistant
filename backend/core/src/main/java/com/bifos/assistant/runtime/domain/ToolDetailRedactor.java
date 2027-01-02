package com.bifos.assistant.runtime.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 도구 설명을 외부로 중계하거나 저장하기 전에 비밀값과 식별자를 제거한다.
 *
 * <p>밖에서 부르는 입구와 글자 상한, 통째로 가리는 조건은 이 클래스가 정한다. 무엇을 비밀로 볼지는 같은 패키지의 규칙 클래스가 나눠 갖는다. 글 하나에 값의 모양과
 * 이름 붙은 값을 거는 순서는 {@link SecretContentRedactor}, {@link ApprovalArgumentsRedactor}, {@link FailedArgumentsRedactor} 가 정한다. 이 클래스는
 * {@link #redactPlain} 의 순서와, 실패한 인자를 가린 뒤 주소, 개인 식별 값, 셸 명령 규칙을 거는 순서를 정한다. 순서가 바뀌면 가린 글이 달라진다.
 */
public final class ToolDetailRedactor {
    /** 가린 뒤 중계하고 저장하는 도구 내용의 글자 상한이다. 실행 사건의 {@code detail} 열 길이와 같다. */
    public static final int DETAIL_LIMIT = 500;

    /** 실패한 도구의 오류 요약 글자 상한이다(스펙 run-trace REQ2). 가린 뒤에 자른다. */
    public static final int ERROR_LIMIT = 200;

    static final String HIDDEN = "[가림]";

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

    /** 실패한 인자를 끝까지 읽지 못해 통째로 가렸다는 표시다. */
    static final String FAILED_ARGUMENTS_UNREADABLE = "[읽지 못한 도구 인자 가림]";

    /** 플러그인의 선언을 찾지 못한 도구의 실패한 인자를 통째로 가린 자리의 글이다. 어느 칸이 비밀인지 모른다. */
    public static final String UNDECLARED_ARGUMENTS_HIDDEN = "[선언을 찾지 못한 도구의 인자 가림]";

    /** 실패한 도구 호출의 가린 인자 글자 상한이다. 원인을 보려면 {@link #DETAIL_LIMIT} 보다 길어야 해 따로 둔다. */
    public static final int FAILED_ARGUMENTS_LIMIT = 2_000;

    private static final int INPUT_LIMIT = 65_536;


    static String redact(String detail, boolean connectorManaged) {
        return redact(detail, connectorManaged, new LinkedHashMap<>());
    }


    /** 값이 서비스가 정한 접두사의 key 로 시작하는가. 식별자만 담을 칸에 key 가 들어왔는지 볼 때 쓴다. */
    public static boolean startsWithKnownKey(String value) {
        return SecretTokenShapes.PREFIXED.matcher(value).find();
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
        return truncate(SecretContentRedactor.redactContent(detail, identifiers), DETAIL_LIMIT);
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
        return truncate(SecretContentRedactor.redactContent(message.strip(), new LinkedHashMap<>()), ERROR_LIMIT);
    }


    /**
     * 실패한 도구 호출의 인자를 가린 뒤 {@link #FAILED_ARGUMENTS_LIMIT} 로 자른다. 성공한 호출에는 부르지 않는다.
     *
     * <p>원인을 실행 기록만으로 보려고 남긴다(docs/features/agent/run-trace/design.md 「실패한 호출의 인자」). 플러그인 도구와 플러그인 호출 뒤의
     * 도구도 통째로 가리지 않고 같은 규칙을 건다. 비밀 이름의 칸, 토큰 모양, UUID 식별자를 가리고, 개인 식별 값 형식({@link PersonalDataPatterns})도
     * 가린다. 칸 이름은 다른 경로보다 넓게 본다({@link SecretKeyNames#isFailedSecretKey}). 계좌와 카드 칸도 통째로 가린다. 글 속 계좌 낱말과 은행 이름 뒤 숫자열,
     * 주소 질의의 비밀 이름 값, 주소의 사용자 정보, {@code curl -u}, {@code sshpass -p}, {@code mysql -p} 의 값도 가린다. 문자열 안 JSON 은 다시
     * 읽어 같은 규칙으로 가린다. 실행 기록에 내용을 남기지 않는 도구({@link WithheldToolContent})는 인자에 로그인 값, 간편인증 본인 정보, 기억할 사실이 실려 원문 대신
     * 까닭만 남긴다. 자르기 전에 가린다. 번호표는 이 글 하나 안에서만 매긴다.
     *
     * @param argsJson plugin 이 보낸 인자의 JSON 글. 없으면 null
     * @param toolName 그 도구의 등록 이름. 모르면 null
     * @return 가린 인자. 인자가 없으면 null
     */
    public static String redactFailedArguments(String argsJson, String toolName) {
        return redactFailedArguments(argsJson, toolName, Set.of());
    }


    /**
     * {@link #redactFailedArguments(String, String)} 와 같다. 도구가 비밀 인자를 선언했으면 모양을 틀려 실패했을 수 있어 칸 이름과 배열의 모양만 남기고 값을 모두
     * 가린다.
     *
     * @param secretArguments 그 도구가 비밀로 선언한 인자 이름. 비어 있으면 지금 규칙으로만 가린다
     */
    public static String redactFailedArguments(String argsJson, String toolName, Set<String> secretArguments) {
        if (argsJson == null || argsJson.isBlank()) {
            return null;
        }
        if (WithheldToolContent.withholdsErrorText(toolName)) {
            return WITHHELD_ARGUMENTS_HIDDEN;
        }
        if (argsJson.length() > INPUT_LIMIT) {
            return "[긴 도구 내용 가림]";
        }
        try {
            String redacted = FailedArgumentsRedactor.redactFailedContent(secretArguments.isEmpty() ? argsJson : DeclaredSecretArguments.shapeOnly(argsJson));
            // 주소의 사용자 정보는 개인 정보 모양보다 먼저 가린다. 이메일 모양이 값의 뒷부분과 호스트를 먼저 잡으면 앞부분이 남는다.
            String masked = UrlSecrets.maskUserInfo(redacted);
            masked = PersonalDataPatterns.mask(masked);
            masked = PersonalDataPatterns.maskAccountAfterWord(masked);
            masked = UrlSecrets.maskQueryValues(masked);
            return truncate(CommandSecrets.maskOptions(masked), FAILED_ARGUMENTS_LIMIT);
        } catch (StackOverflowError ex) {
            // 정규식이 반복 하나를 재귀로 읽어 긴 글에서 스택이 넘칠 수 있다. 기록 수신을 실패시키지 않고 인자를 통째로 가린다.
            return FAILED_ARGUMENTS_UNREADABLE;
        }
    }


    /**
     * 이미 읽은 자유 글의 첫 괄호 안내가 명확한 경우만 기존 글 가림으로 보존한다. 구조나 비밀값 쌍이 모호하면 원래 실패 인자 가림으로 돌아간다.
     * 기존 실행 기록의 실패 인자 경로와 같은 비밀값, 식별자, 주소, 계좌, 셸 명령 규칙 및 길이 상한을 적용한다.
     */
    public static String redactFailedNaturalHeading(String text) {
        if (text == null || text.isBlank() || text.length() > INPUT_LIMIT) {
            return redactFailedArguments(text, null);
        }
        try {
            String redacted = FailedArgumentsRedactor.redactNaturalHeadingOrNull(text);
            if (redacted == null) {
                return redactFailedArguments(text, null);
            }
            // 실패한 인자를 가릴 때와 같은 순서다. 기존 기록 입구의 흐름은 바꾸지 않는다.
            String masked = UrlSecrets.maskUserInfo(redacted);
            masked = PersonalDataPatterns.mask(masked);
            masked = PersonalDataPatterns.maskAccountAfterWord(masked);
            masked = UrlSecrets.maskQueryValues(masked);
            return truncate(CommandSecrets.maskOptions(masked), FAILED_ARGUMENTS_LIMIT);
        } catch (StackOverflowError ex) {
            return FAILED_ARGUMENTS_UNREADABLE;
        }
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
     * 않는다.
     *
     * <p>그 칸의 값이 문자열이거나 문자열 배열이고 문자열마다 영숫자와 {@code _}, {@code -} 로 256자까지일 때만
     * 면제한다. 알려진 접두사의 key 는 그 칸에서도 가린다. 비밀 키 이름의 칸은 선언과 상관없이 가린다.
     *
     * @param identifiers 그 도구가 식별자로 선언한 인자 이름
     */
    public static String redactArguments(String argsJson, Set<String> identifiers) {
        return argsJson == null ? null : ApprovalArgumentsRedactor.redactArgumentsContent(argsJson, identifiers);
    }


    /**
     * {@link #redactArguments(String, Set)} 와 같다. 도구가 비밀 인자를 선언했으면 칸 이름과 배열의 모양만 남기고 값을 모두 가린다.
     *
     * @param secretArguments 그 도구가 비밀로 선언한 인자 이름. 비어 있으면 지금 규칙으로만 가린다
     */
    public static String redactArguments(String argsJson, Set<String> identifiers, Set<String> secretArguments) {
        return redactArguments(secretArguments.isEmpty() ? argsJson : DeclaredSecretArguments.shapeOnly(argsJson), identifiers);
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
        return argsJson != null && ApprovalArgumentsRedactor.hides(argsJson, identifiers);
    }


    /**
     * JSON 으로 읽지 않는 글 하나에 비밀값 규칙만 건다. 맡은 에이전트의 보고처럼 대괄호로 시작해도 JSON 이 아닌 글에 쓴다.
     * UUID 는 바꾸지 않는다.
     */
    public static String redactPlain(String text) {
        return text == null ? null : SecretContentRedactor.redactAssignments(SecretTokenShapes.redactText(text, SecretTokenShapes.KEEP_IDENTIFIERS));
    }


    /**
     * 한 줄이 대상 하나인 목록 글에 {@link #redactPlain} 의 규칙을 건다. 줄에 걸친 비밀값도 가리되, 비밀 이름 뒤의 값이 여는 대괄호나 중괄호로 시작해도 글 전체가
     * 아니라 그 값이 닫히는 줄까지만 가린다. 한 줄 때문에 다른 대상까지 사라지지 않게 한다.
     */
    public static String redactLines(String text) {
        // 이름 붙은 값의 규칙은 U+2028 같은 줄바꿈을 값의 일부로 읽는다. 줄을 나누는 기준과 맞춘다.
        String lines = text.replaceAll("\\R", "\n");
        return SecretContentRedactor.redactAssignments(
            SecretContentRedactor.hideStructuredValues(SecretTokenShapes.redactText(lines, SecretTokenShapes.KEEP_IDENTIFIERS)));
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
        return !SecretContentRedactor.redactAssignments(spaced).equals(spaced);
    }
}
