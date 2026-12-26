package com.bifos.assistant.hermes.domain;

import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 사람이 허용하면 예약 작업에 열어도 되는, 되돌릴 수 있는 쓰기라는 도구 선언({@code scheduled_write})이다.
 *
 * <p>이 선언만으로 쓰기가 열리지는 않는다.
 *
 * @param ask 카드에 보일 문장. 대상 수가 들어갈 자리는 {@code {count}} 다
 * @param items 사람이 읽을 대상 이름이 든 인자
 * @param ids 대상 번호가 든 인자. 새로 만드는 도구처럼 번호가 없으면 null
 * @param undoneBy 되돌리는 도구의 이름. {@code ids} 가 없으면 null
 */
public record ConnectorScheduledWrite(String ask, String items, String ids, String undoneBy) {


    /** 대시보드 plugin 의 {@code SCHEDULED_WRITE_ASK_MAX_CHARS} 와 같다. */
    private static final int ASK_MAX_CHARS = 120;

    private static final Set<String> KEYS = Set.of("ask", "items", "ids", "undone_by");

    private static final Pattern ARGUMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,30}");

    private static final Pattern TOOL = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    /**
     * 선언을 읽는다. 칸이 없거나 읽을 수 없으면 null 이고, 받는 쪽은 닫힌 도구로 다룬다.
     *
     * <p>모르는 칸이 있는 선언도 닫는다. 뜻을 모르는 조건을 버리고 여는 쪽으로 읽지 않는다. 플러그인은 버리지 않는다. 대화에서 쓰는
     * 데는 이 선언이 필요 없다.
     */
    public static ConnectorScheduledWrite read(JsonNode declared) {
        if (declared == null || !declared.isObject() || !KEYS.containsAll(declared.propertyNames())) {
            return null;
        }
        String ask = text(declared, "ask");
        String items = text(declared, "items");
        if (!readableAsk(ask) || !matches(ARGUMENT, items)) {
            return null;
        }
        if (!declared.has("ids") && !declared.has("undone_by")) {
            return new ConnectorScheduledWrite(ask, items, null, null);
        }
        String ids = text(declared, "ids");
        String undoneBy = text(declared, "undone_by");
        return matches(ARGUMENT, ids) && !ids.equals(items) && matches(TOOL, undoneBy)
            ? new ConnectorScheduledWrite(ask, items, ids, undoneBy)
            : null;
    }


    private static boolean readableAsk(String ask) {
        return ask != null
            && !ask.isBlank()
            && ask.codePointCount(0, ask.length()) <= ASK_MAX_CHARS
            && ask.codePoints().noneMatch(Character::isISOControl)
            && ask.replaceFirst("\\{count}", "").chars().noneMatch(letter -> letter == '{' || letter == '}');
    }


    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }


    private static String text(JsonNode declared, String key) {
        JsonNode value = declared.get(key);
        return value != null && value.isString() ? value.stringValue() : null;
    }
}
