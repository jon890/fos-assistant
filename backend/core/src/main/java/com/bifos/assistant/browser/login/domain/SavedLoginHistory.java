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
import java.util.stream.Collectors;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장한 로그인 한 줄의 사용 기록이다({@code browser_saved_login.history}, docs/features/browser/in-chat-login/design.md 의 「PR2 사용 기록」).
 *
 * <p>모양은 {@code {"days": [...], "attempts": [...], "workAttempts": [...], "needsPerson": true}} 다. {@code days} 는 날(UTC)과 종류, 까닭이 같은 사건을 한 항목으로 묶는다.
 * 그래서 항목 수는 하루에 종류와 까닭의 쌍 수를 넘지 못하고, 막은 꺼내기가 몰려도 그날 그 까닭의 수만 늘어 다른 기록을 밀어내지 않는다.
 * 날짜별 묶음은 자르지 않고 사용자를 지울 때까지 남긴다. 꺼내기마다의 줄은 작업 기록이 갖는다(ADR-20261203 / work-log).
 *
 * <p>{@code workAttempts} 는 한 일이 저장한 비밀번호를 넣은 시도이고 24시간 남긴다. 한 일의 시도를 세려고 일의 번호를 함께 적는다. 일의 번호는 처음 실행의 번호나 하위 작업의
 * 번호로 만든다. {@code needsPerson} 은 지난번에 비밀번호를 넣고도 사람이 필요했는가다.
 *
 * <p>아이디, 비밀번호, 대화 번호, 화면 글을 담지 않는다. 바꾸는 메서드는 새 값을 돌려준다.
 */
public final class SavedLoginHistory {

    /** 시도 시각을 남기는 기간이다. */
    public static final Duration ATTEMPT_WINDOW = Duration.ofHours(1);
    /** 일마다의 비밀번호 시도를 남기는 기간이다. */
    private static final Duration WORK_WINDOW = Duration.ofHours(24);
    /** 한 일이 한 사이트에 저장한 비밀번호를 넣는 상한이다. */
    public static final int WORK_ATTEMPTS = 3;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<Day> days;
    private final List<Instant> attempts;
    /** 지난번에 저장한 비밀번호를 넣은 뒤에도 사람이 할 단계(휴대폰 승인, 인증번호)가 나왔는가. */
    private final boolean needsPerson;
    /** 여러 사이트에 쓰는 줄(본인 정보)의 시도다. 상한을 사이트마다 센다. */
    private final List<SiteAttempt> siteAttempts;
    /** 한 일에서 저장한 비밀번호를 넣은 시도다. 상한을 일마다 센다. */
    private final List<WorkAttempt> workAttempts;
    /** 사용자가 직접 고친 본인 정보 칸과 때다. 그 전에 카드로 받은 값의 늦은 저장이 덮지 않게 한다. 값은 없다. */
    private final List<FieldEdit> fieldEdits;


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

    /** 사이트 하나에 저장값을 넣은 시도다. */
    private record SiteAttempt(String site, Instant at) {
    }

    /** 한 일에서 저장한 비밀번호를 넣은 시도다. {@code signedIn} 은 그 뒤 로그인을 마쳤는가다. */
    private record WorkAttempt(String work, Instant at, boolean signedIn) {
    }

    /** 사용자가 칸 하나를 고친 때다. */
    private record FieldEdit(String field, Instant at) {
    }

    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸지 않는다. */
    private record Stored(List<StoredDay> days, List<String> attempts, Boolean needsPerson, List<StoredSiteAttempt> siteAttempts, List<StoredWorkAttempt> workAttempts,
        List<StoredFieldEdit> fieldEdits) {
    }

    private record StoredWorkAttempt(String work, String at, boolean signedIn) {
    }

    private record StoredFieldEdit(String field, String at) {
    }

    private record StoredSiteAttempt(String site, String at) {
    }

    private record StoredDay(String day, String kind, String result, int count, String lastAt) {
    }


    private SavedLoginHistory(List<Day> days, List<Instant> attempts, boolean needsPerson, List<SiteAttempt> siteAttempts, List<WorkAttempt> workAttempts,
        List<FieldEdit> fieldEdits) {
        this.days = List.copyOf(days);
        this.attempts = List.copyOf(attempts);
        this.needsPerson = needsPerson;
        this.siteAttempts = List.copyOf(siteAttempts);
        this.workAttempts = List.copyOf(workAttempts);
        this.fieldEdits = List.copyOf(fieldEdits);
    }


    public static SavedLoginHistory empty() {
        return new SavedLoginHistory(List.of(), List.of(), false, List.of(), List.of(), List.of());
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
        List<SiteAttempt> siteAttempts = new ArrayList<>();
        for (StoredSiteAttempt item : Optional.ofNullable(stored.siteAttempts()).orElse(List.of())) {
            if (item != null && item.site() != null) {
                readInstant(item.at()).ifPresent(at -> siteAttempts.add(new SiteAttempt(item.site(), at)));
            }
        }
        List<WorkAttempt> workAttempts = new ArrayList<>();
        for (StoredWorkAttempt item : Optional.ofNullable(stored.workAttempts()).orElse(List.of())) {
            if (item != null && item.work() != null) {
                readInstant(item.at()).ifPresent(at -> workAttempts.add(new WorkAttempt(item.work(), at, item.signedIn())));
            }
        }
        List<FieldEdit> fieldEdits = new ArrayList<>();
        for (StoredFieldEdit item : Optional.ofNullable(stored.fieldEdits()).orElse(List.of())) {
            if (item != null && item.field() != null) {
                readInstant(item.at()).ifPresent(at -> fieldEdits.add(new FieldEdit(item.field(), at)));
            }
        }
        return new SavedLoginHistory(days, attempts, Boolean.TRUE.equals(stored.needsPerson()), siteAttempts, workAttempts, fieldEdits);
    }


    /** 사건 하나를 더하고 1시간이 지난 시도를 뺀다. */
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
        return new SavedLoginHistory(next, attempts, needsPerson, siteAttempts, workAttempts, fieldEdits).pruned(now);
    }


    /** 실제로 다시 로그인을 시도한 시각을 더하고 1시간이 지난 시도를 뺀다. 상한 판정이 이것만 센다. */
    public SavedLoginHistory attempt(Instant now) {
        List<Instant> next = new ArrayList<>(attempts);
        next.add(now);
        return new SavedLoginHistory(days, next, needsPerson, siteAttempts, workAttempts, fieldEdits).pruned(now);
    }


    /** 그 사이트에 저장값을 넣은 시각을 더하고 1시간이 지난 시도를 뺀다. */
    public SavedLoginHistory attempt(String site, Instant now) {
        List<SiteAttempt> next = new ArrayList<>(siteAttempts);
        next.add(new SiteAttempt(site, now));
        return new SavedLoginHistory(days, attempts, needsPerson, next, workAttempts, fieldEdits).pruned(now);
    }


    /** 그 일이 저장한 비밀번호를 더 넣어도 되는가. 세 번까지이고, 그 일에서 로그인을 마친 뒤에는 한 번만 더다. */
    public boolean allows(String work, Instant now) {
        return attemptsLeft(work, now) > 0;
    }


    /** 그 일이 저장한 비밀번호를 더 넣을 수 있는 횟수다. */
    public int attemptsLeft(String work, Instant now) {
        List<WorkAttempt> mine = pruned(now).workAttempts.stream().filter(attempt -> attempt.work().equals(work)).toList();
        int left = WORK_ATTEMPTS - mine.size();
        long afterSignIn = mine.stream().dropWhile(attempt -> !attempt.signedIn()).skip(1).count();
        return mine.stream().anyMatch(WorkAttempt::signedIn) ? (int)Math.min(left, 1 - afterSignIn) : left;
    }


    /** 그 일이 저장한 비밀번호를 넣기 직전에 시도를 더한다. */
    public SavedLoginHistory attemptOf(String work, Instant at) {
        List<WorkAttempt> next = new ArrayList<>(workAttempts);
        next.add(new WorkAttempt(work, at, false));
        return withWork(next).pruned(at);
    }


    /** 값을 넣지 않고 끝난 시도를 되돌린다. */
    public SavedLoginHistory withoutAttempt(String work, Instant at) {
        List<WorkAttempt> next = new ArrayList<>(workAttempts);
        next.remove(new WorkAttempt(work, at, false));
        return withWork(next);
    }


    /** 그 일의 마지막 시도로 로그인을 마쳤다고 적는다. */
    public SavedLoginHistory signedIn(String work) {
        List<WorkAttempt> next = new ArrayList<>(workAttempts);
        for (int i = next.size() - 1; i >= 0; i--) {
            if (next.get(i).work().equals(work)) {
                next.set(i, new WorkAttempt(work, next.get(i).at(), true));
                break;
            }
        }
        return withWork(next);
    }


    private SavedLoginHistory withWork(List<WorkAttempt> next) {
        return new SavedLoginHistory(days, attempts, needsPerson, siteAttempts, next, fieldEdits);
    }


    /** 사용자가 직접 고친 칸을 더한다. 카드의 승인 기다림보다 긴 1시간 동안만 남긴다. */
    public SavedLoginHistory edited(Set<String> fields, Instant now) {
        List<FieldEdit> next = new ArrayList<>(fieldEdits);
        fields.forEach(field -> next.add(new FieldEdit(field, now)));
        return new SavedLoginHistory(days, attempts, needsPerson, siteAttempts, workAttempts, next).pruned(now);
    }


    /** 그때나 그 뒤에 사용자가 직접 고친 칸이다. */
    public Set<String> editedSince(Instant since) {
        return fieldEdits.stream().filter(edit -> !edit.at().isBefore(since)).map(FieldEdit::field).collect(Collectors.toSet());
    }


    /** 최근 1시간 안에 그 사이트에 저장값을 넣은 횟수다. */
    public int recentAttempts(String site, Instant now) {
        return (int)pruned(now).siteAttempts.stream().filter(attempt -> attempt.site().equals(site)).count();
    }


    /** 최근 1시간 안의 시도 수다. */
    public int recentAttempts(Instant now) {
        return pruned(now).attempts.size();
    }


    /** 1시간이 지난 시도를 뺀다. 날짜별 묶음은 그대로 둔다. */
    public SavedLoginHistory pruned(Instant now) {
        Instant attemptFrom = now.minus(ATTEMPT_WINDOW);
        List<Instant> keptAttempts = attempts.stream().filter(at -> at.isAfter(attemptFrom)).toList();
        List<SiteAttempt> keptSiteAttempts = siteAttempts.stream().filter(attempt -> attempt.at().isAfter(attemptFrom)).toList();
        List<WorkAttempt> keptWorkAttempts = workAttempts.stream().filter(attempt -> attempt.at().isAfter(now.minus(WORK_WINDOW))).toList();
        return new SavedLoginHistory(days, keptAttempts, needsPerson, keptSiteAttempts, keptWorkAttempts, fieldEdits.stream().filter(edit -> edit.at().isAfter(attemptFrom)).toList());
    }


    public boolean isEmpty() {
        return days.isEmpty() && attempts.isEmpty() && !needsPerson && siteAttempts.isEmpty() && workAttempts.isEmpty() && fieldEdits.isEmpty();
    }


    /** 마지막 사건이 늦은 것부터다. */
    public List<Day> days() {
        return days.stream().sorted(Comparator.comparing(Day::lastAt).reversed()).toList();
    }


    /**
     * 가장 최근의 다시 로그인이 사람이 할 단계(인증번호, 앱 승인)에서 멈췄는가. 값을 새로 저장하거나 바꾼 뒤와 로그인에 성공한 뒤에는 거짓이다. 시도하지 않고
     * 남긴 사건(상한, 로그인 화면 아님, 방식 없음, 막음)은 보지 않는다. 사람 없는 실행이 해 보지 않을 줄을 고른다.
     */
    public boolean lastNeededHuman() {
        return days().stream()
            .filter(item -> item.kind() == SavedLoginEvent.USED || item.kind() == SavedLoginEvent.SAVED || item.kind() == SavedLoginEvent.REPLACED
                || (item.kind() == SavedLoginEvent.FAILED && (item.result() == SavedLoginReason.NEEDS_HUMAN
                    || item.result() == SavedLoginReason.WRONG_PASSWORD || item.result() == SavedLoginReason.TIMEOUT)))
            .findFirst().filter(item -> item.kind() == SavedLoginEvent.FAILED && item.result() == SavedLoginReason.NEEDS_HUMAN).isPresent();
    }


    /** 지난번에 저장한 비밀번호를 넣은 뒤에도 사람이 할 단계가 나왔는가. 사용자가 없는 실행이 미리 알고 정하게 비서에게 준다. */
    public boolean needsPerson() {
        return needsPerson;
    }


    /** 사람이 할 단계가 나왔는지를 적는다. 사람 없이 로그인에 성공했을 때만 거짓으로 돌린다. */
    public SavedLoginHistory needsPerson(boolean needed) {
        return new SavedLoginHistory(days, attempts, needed, siteAttempts, workAttempts, fieldEdits);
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
        return JSON.writeValueAsString(new Stored(storedDays, attempts.stream().map(Instant::toString).toList(), needsPerson ? true : null,
            siteAttempts.stream().map(attempt -> new StoredSiteAttempt(attempt.site(), attempt.at().toString())).toList(),
            workAttempts.stream().map(attempt -> new StoredWorkAttempt(attempt.work(), attempt.at().toString(), attempt.signedIn())).toList(),
            fieldEdits.stream().map(edit -> new StoredFieldEdit(edit.field(), edit.at().toString())).toList()));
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
