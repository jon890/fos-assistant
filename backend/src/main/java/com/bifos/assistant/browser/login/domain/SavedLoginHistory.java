package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장한 로그인 한 줄의 사용 기록이다({@code browser_saved_login.history}, docs/features/browser/in-chat-login/design.md 의 「PR2 사용 기록」).
 *
 * <p>모양은 {@code {"days": [...], "attempts": [...]}} 다. {@code days} 는 날(UTC)과 종류, 까닭이 같은 사건을 한 항목으로 묶는다.
 * 그래서 항목 수는 90일 × 종류와 까닭의 쌍 수를 넘지 못하고, 막은 꺼내기가 몰려도 그날 그 까닭의 수만 늘어 다른 기록을 밀어내지 않는다.
 * 개수로 자르지 않고 90일로만 자른다. {@code attempts} 는 최근 1시간에 실제로 다시 로그인을 시도한 시각이고 다시 로그인(PR3)이
 * 더한다({@link #attempt}). 1시간이 지난 것은 뺀다.
 *
 * <p>{@code accesses} 는 값을 푸는 시도 하나하나다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 저장한 로그인 꺼내기 기록」).
 * 풀기 직전에 먼저 남기고 결과는 같은 항목에 붙인다. 공통 작업 기록으로 옮기기 전까지 기간 정리({@link #pruned})에서 빼지 않는다.
 *
 * <p>아이디, 비밀번호, 암호문, 대화 번호, 화면 글을 담지 않는다. 실행 번호는 꺼내기 항목에만 있다. 바꾸는 메서드는 새 값을 돌려준다.
 */
public final class SavedLoginHistory {

    /** 기록을 남기는 기간이다. */
    public static final Duration KEEP = Duration.ofDays(90);
    /** 시도 시각을 남기는 기간이다. */
    public static final Duration ATTEMPT_WINDOW = Duration.ofHours(1);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<Day> days;
    private final List<Instant> attempts;
    private final List<Access> accesses;


    /**
     * 묶은 항목 하나다.
     *
     * @param day 사건이 난 UTC 날짜
     * @param kind 종류
     * @param result 까닭. 까닭이 없는 종류(저장, 바꾸기, 지우기, 사용)는 비어 있다
     * @param count 그날 같은 종류와 까닭의 사건 수
     * @param lastAt 그 가운데 마지막 사건의 시각
     */
    public record Day(LocalDate day, SavedLoginEvent kind, SavedLoginReason result, int count, Instant lastAt) {

        public Day {
            Objects.requireNonNull(day, "day");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(lastAt, "lastAt");
        }


        private boolean sameGroup(LocalDate otherDay, SavedLoginEvent otherKind, SavedLoginReason otherResult) {
            return day.equals(otherDay) && kind == otherKind && result == otherResult;
        }
    }

    /**
     * 값을 푸는 시도 하나다.
     *
     * @param id 접근 식별자. 공통 작업 기록으로 옮길 때 중복을 가린다
     * @param at 풀기 직전 시각
     * @param purpose 목적. {@code relogin}(다시 로그인에 넣기)이나 {@code owner_view}(주인에게 아이디 보이기)
     * @param fields 풀려는 칸. {@code username}, {@code password}
     * @param execution 다시 로그인을 부른 실행 번호. 없으면 null
     * @param result 결과. {@code ok}, {@code failed}, 아직 모르면 null
     * @param resultAt 결과를 붙인 시각. 없으면 null
     */
    public record Access(String id, Instant at, String purpose, List<String> fields, Long execution, String result, Instant resultAt) {

        public Access {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(purpose, "purpose");
            fields = List.copyOf(fields);
        }
    }

    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸지 않는다. */
    private record Stored(List<StoredDay> days, List<String> attempts, List<StoredAccess> accesses) {
    }

    private record StoredAccess(String id, String at, String purpose, List<String> fields, Long execution, String result, String resultAt) {
    }

    private record StoredDay(String day, String kind, String result, int count, String lastAt) {
    }


    private SavedLoginHistory(List<Day> days, List<Instant> attempts, List<Access> accesses) {
        this.days = List.copyOf(days);
        this.attempts = List.copyOf(attempts);
        this.accesses = List.copyOf(accesses);
    }


    public static SavedLoginHistory empty() {
        return new SavedLoginHistory(List.of(), List.of(), List.of());
    }


    /** 칸의 JSON 을 읽는다. 비었거나 읽지 못하면 빈 기록이고, 모르는 종류와 까닭의 항목은 버린다. */
    public static SavedLoginHistory parse(String json) {
        if (json == null || json.isBlank()) {
            return empty();
        }
        Stored stored;
        try {
            stored = JSON.readValue(json, Stored.class);
        } catch (JacksonException e) {
            return empty();
        }
        List<Day> days = new ArrayList<>();
        for (StoredDay item : Optional.ofNullable(stored.days()).orElse(List.of())) {
            readDay(item).ifPresent(days::add);
        }
        List<Instant> attempts = new ArrayList<>();
        for (String at : Optional.ofNullable(stored.attempts()).orElse(List.of())) {
            readInstant(at).ifPresent(attempts::add);
        }
        List<Access> accesses = new ArrayList<>();
        for (StoredAccess item : Optional.ofNullable(stored.accesses()).orElse(List.of())) {
            readAccess(item).ifPresent(accesses::add);
        }
        return new SavedLoginHistory(days, attempts, accesses);
    }


    /** 사건 하나를 더하고 90일이 지난 항목과 1시간이 지난 시도를 뺀다. */
    public SavedLoginHistory add(SavedLoginEvent kind, SavedLoginReason result, Instant now) {
        LocalDate day = LocalDate.ofInstant(now, ZoneOffset.UTC);
        List<Day> next = new ArrayList<>();
        boolean merged = false;
        for (Day item : days) {
            if (!merged && item.sameGroup(day, kind, result)) {
                Instant last = item.lastAt().isAfter(now) ? item.lastAt() : now;
                next.add(new Day(day, kind, result, item.count() + 1, last));
                merged = true;
            } else {
                next.add(item);
            }
        }
        if (!merged) {
            next.add(new Day(day, kind, result, 1, now));
        }
        return new SavedLoginHistory(next, attempts, accesses).pruned(now);
    }


    /** 실제로 다시 로그인을 시도한 시각을 더하고 1시간이 지난 시도를 뺀다. 상한 판정이 이것만 센다. */
    public SavedLoginHistory attempt(Instant now) {
        List<Instant> next = new ArrayList<>(attempts);
        next.add(now);
        return new SavedLoginHistory(days, next, accesses).pruned(now);
    }


    /** 값을 풀기 직전의 접근을 더한다. */
    public SavedLoginHistory access(Access access) {
        List<Access> next = new ArrayList<>(accesses);
        next.add(access);
        return new SavedLoginHistory(days, attempts, next);
    }


    /** 그 접근에 결과를 붙인다. 없는 접근이면 그대로다. */
    public SavedLoginHistory settle(String accessId, String result, Instant at) {
        List<Access> next = accesses.stream()
            .map(item -> item.id().equals(accessId) ? new Access(item.id(), item.at(), item.purpose(), item.fields(), item.execution(), result, at) : item)
            .toList();
        return new SavedLoginHistory(days, attempts, next);
    }


    /** 값을 푼 시도다. 남긴 순서대로다. */
    public List<Access> accesses() {
        return accesses;
    }


    /** 최근 1시간 안의 시도 수다. */
    public int recentAttempts(Instant now) {
        return pruned(now).attempts.size();
    }


    /** 90일이 지난 항목과 1시간이 지난 시도를 뺀다. 날은 UTC 날짜로 센다. 꺼내기 항목은 공통 작업 기록으로 옮기기 전까지 남긴다. */
    public SavedLoginHistory pruned(Instant now) {
        LocalDate oldest = LocalDate.ofInstant(now.minus(KEEP), ZoneOffset.UTC);
        Instant attemptFrom = now.minus(ATTEMPT_WINDOW);
        List<Day> keptDays = days.stream().filter(item -> !item.day().isBefore(oldest)).toList();
        List<Instant> keptAttempts = attempts.stream().filter(at -> at.isAfter(attemptFrom)).toList();
        return new SavedLoginHistory(keptDays, keptAttempts, accesses);
    }


    public boolean isEmpty() {
        return days.isEmpty() && attempts.isEmpty() && accesses.isEmpty();
    }


    /** 마지막 사건이 늦은 것부터다. */
    public List<Day> days() {
        return days.stream().sorted(Comparator.comparing(Day::lastAt).reversed()).toList();
    }


    public String toJson() {
        List<StoredDay> storedDays = days.stream()
            .map(item -> new StoredDay(
                item.day().toString(),
                item.kind().name(),
                item.result() == null ? null : item.result().code(),
                item.count(),
                item.lastAt().toString()))
            .toList();
        List<String> storedAttempts = attempts.stream().map(Instant::toString).toList();
        List<StoredAccess> storedAccesses = accesses.stream()
            .map(item -> new StoredAccess(item.id(), item.at().toString(), item.purpose(), item.fields(), item.execution(), item.result(),
                item.resultAt() == null ? null : item.resultAt().toString()))
            .toList();
        return JSON.writeValueAsString(new Stored(storedDays, storedAttempts, storedAccesses));
    }


    private static Optional<Day> readDay(StoredDay item) {
        if (item == null || item.day() == null || item.kind() == null || item.count() < 1) {
            return Optional.empty();
        }
        Optional<SavedLoginEvent> kind = readKind(item.kind());
        Optional<Instant> lastAt = readInstant(item.lastAt());
        Optional<SavedLoginReason> result = Optional.ofNullable(item.result()).flatMap(SavedLoginReason::fromCode);
        if (kind.isEmpty() || lastAt.isEmpty() || (item.result() != null && result.isEmpty())) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Day(LocalDate.parse(item.day()), kind.get(), result.orElse(null), item.count(), lastAt.get()));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }


    private static Optional<Access> readAccess(StoredAccess item) {
        if (item == null || item.id() == null || item.purpose() == null) {
            return Optional.empty();
        }
        Optional<Instant> at = readInstant(item.at());
        if (at.isEmpty()) {
            return Optional.empty();
        }
        List<String> fields = Optional.ofNullable(item.fields()).orElse(List.of()).stream().filter(Objects::nonNull).toList();
        return Optional.of(new Access(item.id(), at.get(), item.purpose(), fields, item.execution(), item.result(), readInstant(item.resultAt()).orElse(null)));
    }


    private static Optional<SavedLoginEvent> readKind(String name) {
        return Arrays.stream(SavedLoginEvent.values()).filter(kind -> kind.name().equals(name)).findFirst();
    }


    private static Optional<Instant> readInstant(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(value));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
