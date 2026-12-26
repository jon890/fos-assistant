package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.connector.connection.domain.type.EventWatchResult;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 바인딩 하나의 사건 감지 상태다(ADR-20261105 / event-watch). {@code agent_connector_binding.event_watch_state} 에 JSON 글로 둔다.
 *
 * <p>확인마다 줄을 쌓지 않고 이 값 하나를 덮어쓴다. 칸의 뜻은 {@code backend/docs/data-schema.md} 의 「agent_connector_binding」 이
 * 갖는다.
 *
 * @param checkpoint 확인 지점. 결과를 다 쓴 마지막 조회를 시작한 Control Plane 의 시각이다. 메일의 {@code Date} 머리가 아니다
 * @param seen 겹침 구간에서 이미 본 식별자와 처음 본 시각
 * @param lastCheckedAt 마지막으로 확인한 시각
 * @param lastResult 마지막 확인의 결과
 * @param lastNewCount 마지막 확인에서 센 새 항목 수
 * @param failures 연결 문제로 연달아 실패한 수
 * @param day {@code runs} 를 센 날. 서비스 시간대의 날짜다
 * @param runs 그날 연 사건 실행 수
 * @param enabledAt 켠 시각. 겹쳐 받더라도 이 시각 앞은 받지 않아 켜기 전에 온 메일로 깨우지 않는다
 * @param failureNotified 이번 연속 실패에 다시 연결 알림을 냈는가. 목록을 받으면 실패 수와 함께 비운다
 * @param slowReads 새 항목 없이 시간 때문에 연달아 끊긴 조회 수. 시간 안에 읽거나 새 항목을 받으면 비운다. 연결 문제가 아니라 {@code failures} 와 따로 센다
 */
public record EventWatchState(
    Instant checkpoint,
    List<Seen> seen,
    Instant lastCheckedAt,
    EventWatchResult lastResult,
    int lastNewCount,
    int failures,
    LocalDate day,
    int runs,
    Instant enabledAt,
    boolean failureNotified,
    int slowReads) {


    /** 모르는 칸과 없는 칸을 받는다. 앞 버전이 쓴 JSON 에 뒤에 더한 칸이 없어도 기본값으로 읽고, 지운 칸은 버린다. */
    private static final JsonMapper JSON = JsonMapper.builder()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .build();

    public EventWatchState {
        seen = seen == null ? List.of() : List.copyOf(seen);
    }


    /**
     * 이미 본 식별자 하나다.
     *
     * @param at Control Plane 이 처음 본 시각. 겹침 구간을 벗어나면 지운다
     */
    public record Seen(String id, Instant at) {
    }


    /** 켤 때의 상태다. 지점은 켠 시각이라 켜기 전에 온 메일로 깨우지 않는다. */
    public static EventWatchState fresh(Instant now) {
        return new EventWatchState(micros(now), List.of(), null, null, 0, 0, null, 0, micros(now), false, 0);
    }


    /** 다음 조회가 받을 시작 시각이다. 지점보다 {@code overlap} 앞이되 켠 시각보다 앞서지 않는다. */
    public Instant since(Duration overlap) {
        Instant overlapped = checkpoint.minus(overlap);
        return enabledAt != null && overlapped.isBefore(enabledAt) ? enabledAt : overlapped;
    }


    /** 그날 연 사건 실행 수다. 날이 바뀌었으면 0 이다. */
    public int runsOn(LocalDate today) {
        return today.equals(day) ? runs : 0;
    }


    /** 지점과 이미 본 식별자를 그대로 두고 마지막 결과만 적는다. */
    public EventWatchState checked(Instant now, EventWatchResult result, int newCount) {
        return new EventWatchState(checkpoint, seen, micros(now), result, newCount, failures, day, runs, enabledAt,
            failureNotified, slowReads);
    }


    /** 목록을 받았다. 연결 실패 수와 다시 연결 알림 표시, 늦은 조회 수를 비운다. 지점은 옮기지 않는다. */
    public EventWatchState reachable() {
        return new EventWatchState(checkpoint, seen, lastCheckedAt, lastResult, lastNewCount, 0, day, runs, enabledAt,
            false, 0);
    }


    /** 새 항목을 받기 전에 시간이 다 되어 조회가 끊겼다. 연결은 되므로 연결 실패 수는 비우고, 다음 확인이 다시 읽게 지점은 옮기지 않는다. */
    public EventWatchState readSlowly(Instant now) {
        return new EventWatchState(checkpoint, seen, micros(now), EventWatchResult.FAILED, 0, 0, day, runs, enabledAt,
            false, slowReads + 1);
    }


    /** 목록을 받지 못했다. 연결 문제({@code connectionProblem})일 때만 연속 실패 수를 늘린다. 지점은 옮기지 않는다. */
    public EventWatchState failed(Instant now, boolean connectionProblem) {
        return new EventWatchState(checkpoint, seen, micros(now), EventWatchResult.FAILED, 0,
            connectionProblem ? failures + 1 : failures, day, runs, enabledAt, failureNotified, slowReads);
    }


    /** 이번 연속 실패에 다시 연결 알림을 냈다고 적는다. */
    public EventWatchState failureNoticed() {
        return new EventWatchState(checkpoint, seen, lastCheckedAt, lastResult, lastNewCount, failures, day, runs,
            enabledAt, true, slowReads);
    }


    /**
     * 그 조회의 결과를 썼다. 지점과 이미 본 식별자를 바꾼다.
     *
     * @param nextCheckpoint 새 지점. 다 썼으면 조회를 시작한 시각이고, 남은 항목이 있으면 앞 지점 그대로다
     * @param nowSeen 겹침 구간 안에 남길 이미 본 식별자
     * @param woke 이번에 사건 실행을 열었으면 참. 그날의 실행 수를 하나 늘린다
     */
    public EventWatchState consumed(Instant nextCheckpoint, List<Seen> nowSeen, boolean woke, LocalDate today) {
        int todayRuns = runsOn(today) + (woke ? 1 : 0);
        return new EventWatchState(micros(nextCheckpoint), nowSeen, lastCheckedAt, lastResult, lastNewCount, failures,
            today, todayRuns, enabledAt, failureNotified, slowReads);
    }


    /** 저장할 JSON 글이다. */
    public String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write event watch state", ex);
        }
    }


    /** 저장된 JSON 글을 읽는다. 비었으면 null 이다. 읽지 못하면 저장 오류로 전한다. */
    public static EventWatchState fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(json, EventWatchState.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read event watch state", ex);
        }
    }


    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }
}
