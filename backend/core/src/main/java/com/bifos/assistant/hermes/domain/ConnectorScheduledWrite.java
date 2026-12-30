package com.bifos.assistant.hermes.domain;

import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 사용자가 시키면 예약 작업이 묻지 않고 해도 되는, 되돌릴 수 있는 쓰기라는 도구 선언({@code scheduled_write})이다.
 *
 * <p>이 선언만으로 쓰기가 열리지는 않는다.
 *
 * @param items 사람이 읽을 대상 이름이 든 인자
 * @param ids 대상 번호가 든 인자. 새로 만드는 도구처럼 번호가 없으면 null
 * @param undoneBy 되돌리는 도구의 이름. {@code ids} 가 없으면 null
 * @param target 어디에 쓰는지의 번호가 든 인자. 선언하면 예약에 저장한 번호와 같은 호출만 열린다. 예약마다 쓸 곳을 정하지 않는 도구면 null
 * @param targetLink 그 번호의 문서를 여는 주소의 모양. {@code {target}} 자리에 번호를 넣는다. 없으면 null
 */
public record ConnectorScheduledWrite(String items, String ids, String undoneBy, String target, String targetLink) {


    private static final Set<String> KEYS = Set.of("items", "ids", "undone_by", "target", "target_link");

    private static final Pattern ARGUMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,30}");

    private static final Pattern TOOL = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    private static final String LINK_SLOT = "{target}";

    private static final Pattern LINK = Pattern.compile("https://[a-z0-9.-]+/[A-Za-z0-9/_.~-]*\\{target}[A-Za-z0-9/_.~-]*");

    /** 주소의 한 마디에 그대로 넣어도 뜻이 바뀌지 않는 번호다. */
    private static final Pattern LINKABLE = Pattern.compile("[A-Za-z0-9_-]{1,200}");

    /** 예약마다 쓸 곳을 정하지 않는 도구다. */
    public ConnectorScheduledWrite(String items, String ids, String undoneBy) {
        this(items, ids, undoneBy, null, null);
    }


    /** 그 번호의 문서를 여는 주소다. 주소의 모양을 선언하지 않았거나 번호의 형식이 다르면 null 이다. */
    public String linkTo(String id) {
        return targetLink != null && matches(LINKABLE, id) ? targetLink.replace(LINK_SLOT, id) : null;
    }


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
        String items = text(declared, "items");
        if (!matches(ARGUMENT, items)) {
            return null;
        }
        String target = text(declared, "target");
        if (declared.has("target") && (!matches(ARGUMENT, target) || target.equals(items))) {
            return null;
        }
        String targetLink = text(declared, "target_link");
        if (declared.has("target_link") && (target == null || !matches(LINK, targetLink))) {
            return null;
        }
        if (!declared.has("ids") && !declared.has("undone_by")) {
            return new ConnectorScheduledWrite(items, null, null, target, targetLink);
        }
        String ids = text(declared, "ids");
        String undoneBy = text(declared, "undone_by");
        return matches(ARGUMENT, ids) && !ids.equals(items) && !ids.equals(target) && matches(TOOL, undoneBy)
            ? new ConnectorScheduledWrite(items, ids, undoneBy, target, targetLink)
            : null;
    }


    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }


    private static String text(JsonNode declared, String key) {
        JsonNode value = declared.get(key);
        return value != null && value.isString() ? value.stringValue() : null;
    }
}
