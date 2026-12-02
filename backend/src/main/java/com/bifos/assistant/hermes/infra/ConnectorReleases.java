package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.ConnectorChange;
import com.bifos.assistant.hermes.application.dto.ConnectorRelease;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * 카탈로그 항목의 {@code version}, {@code changes}, {@code changelog_url} 을 다시 검증해 읽는다.
 *
 * <p>규칙의 원본은 {@code hermes/connectors/README.md} 의 「버전과 바뀐 점」 이고, 대시보드 plugin 의
 * {@code connector_release.py} 와 같은 입력에 같은 답을 낸다. 한쪽을 바꾸면 다른 쪽도 바꾼다. 틀린 칸은 그 칸만 null 로 두고
 * 어떤 입력에도 예외를 밖으로 던지지 않는다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorReleases {

    /** 대시보드와 같은 식이다. {@code matches()} 로 쓴다. */
    private static final Pattern VERSION = Pattern.compile("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)");

    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /** 대시보드와 같은 제어 문자다. 일부만 걸려도 버리므로 {@code find()} 로 쓴다. */
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f\\x7f-\\x9f\\u2028\\u2029]");

    private static final int CHANGES_MAX = 3;

    private static final int ITEMS_MAX = 10;

    private static final int ITEM_MAX_CHARS = 300;


    /** 카탈로그 항목 하나에서 버전과 바뀐 점, 기록 주소를 읽는다. 없거나 틀린 칸은 null 이다. */
    static ConnectorRelease read(JsonNode item) {
        String version = version(item);
        List<ConnectorChange> changes = version == null ? null : changes(item, version);
        String changelogUrl = ConnectorAppearances.field(item, "changelog_url", item.get("changelog_url"));
        return new ConnectorRelease(version, changes, changelogUrl);
    }


    private static String version(JsonNode item) {
        JsonNode declared = item.get("version");
        if (declared == null || declared.isNull()) {
            return null;
        }
        String value = declared.isString() && VERSION.matcher(declared.asString()).matches() ? declared.asString() : null;
        if (value == null) {
            warn(item, "version");
        }
        return value;
    }


    private static List<ConnectorChange> changes(JsonNode item, String version) {
        JsonNode declared = item.get("changes");
        if (declared == null || declared.isNull()) {
            return null;
        }
        List<ConnectorChange> changes;
        try {
            changes = parse(declared, version);
        } catch (RuntimeException ex) {
            changes = null;
        }
        if (changes == null) {
            warn(item, "changes");
        }
        return changes;
    }


    private static List<ConnectorChange> parse(JsonNode declared, String version) {
        if (!declared.isArray() || declared.isEmpty() || declared.size() > CHANGES_MAX) {
            return null;
        }
        List<ConnectorChange> changes = new ArrayList<>();
        for (JsonNode change : declared) {
            ConnectorChange read = change(change);
            if (read == null) {
                return null;
            }
            if (!changes.isEmpty() && compare(changes.getLast().version(), read.version()) <= 0) {
                return null;
            }
            changes.add(read);
        }
        return changes.getFirst().version().equals(version) ? changes : null;
    }


    private static ConnectorChange change(JsonNode change) {
        if (!change.isObject()) {
            return null;
        }
        JsonNode version = change.get("version");
        JsonNode date = change.get("date");
        JsonNode items = change.get("items");
        if (version == null || !version.isString() || !VERSION.matcher(version.asString()).matches()
            || date == null || !date.isString() || !realDate(date.asString())
            || items == null || !items.isArray() || items.isEmpty() || items.size() > ITEMS_MAX) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        for (JsonNode line : items) {
            if (!line.isString() || !validItem(line.asString())) {
                return null;
            }
            lines.add(line.asString());
        }
        return new ConnectorChange(version.asString(), date.asString(), lines);
    }


    private static boolean realDate(String value) {
        if (!DATE.matcher(value).matches()) {
            return false;
        }
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }


    /** 길이는 대시보드의 Python {@code len} 과 같게 코드 포인트로 센다. */
    private static boolean validItem(String value) {
        return !value.isBlank()
            && value.codePointCount(0, value.length()) <= ITEM_MAX_CHARS
            && !CONTROL.matcher(value).find();
    }


    private static int compare(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        for (int i = 0; i < 3; i++) {
            int order = Long.compare(Long.parseLong(a[i]), Long.parseLong(b[i]));
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }


    private static void warn(JsonNode item, String field) {
        JsonNode id = item.get("id");
        log.warn("커넥터 카드 칸을 버렸다 connector={} field={}", id != null && id.isString() ? id.asString() : null, field);
    }
}
