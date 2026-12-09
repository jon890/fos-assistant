package com.bifos.assistant.usage.responsetime.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 관리자 실행 상세가 읽는 실행 하나의 준비 시간과 모델 왕복이다(응답 시간 추이 스펙 REQ12).
 *
 * <p>일반 실행 트리와 사용량 목록에는 넣지 않는다(REQ13). 빈 경우를 화면이 구별하도록 측정 여부, session 의 완전성, 캐시 미보고를 그대로 둔다.
 *
 * @param executionId 실행 번호
 * @param measured 응답 시간 측정을 연 실행인가. 거짓이면 이 기록 전 실행이거나 사람이 보낸 turn 이 아니다
 * @param preparation 제출까지의 준비 시간 칸. 측정하지 않았거나 제출하지 못한 실행은 null 이다
 * @param sessions 모델을 부른 실제 session 마다 받은 왕복. 루트 session 이 먼저 온다
 */
public record ExecutionResponseTime(long executionId, boolean measured, PrepTimes preparation, List<Session> sessions) {

    public ExecutionResponseTime {
        sessions = List.copyOf(sessions);
    }


    /** 준비 시간 칸이다. 모두 밀리초이고 칸 합이 {@code totalMs} 다. */
    public record PrepTimes(long waitMs, long saveMs, long contextMs, long memoryMs, long tierMs, long otherMs, long totalMs) {
    }


    /**
     * session 하나가 보고한 왕복이다.
     *
     * @param child Hermes 내장 하위 에이전트의 session 인가
     * @param complete 모든 turn 의 끝 보고를 받았고 예상 수만큼 왕복이 빠짐없이 왔는가
     * @param expectedCalls 끝 보고가 알린 왕복 수의 합. 끝 보고를 받지 못한 turn 이 있으면 null 이다
     */
    public record Session(String sessionId, boolean child, boolean complete, Integer expectedCalls, List<Call> calls) {

        public Session {
            calls = List.copyOf(calls);
        }
    }


    /**
     * 왕복 하나다.
     *
     * @param turn session 안의 왕복을 끝난 시각 순으로 놓고 turn 이 처음 나온 순서로 매긴 번호. 1부터다
     * @param cacheReadTokens null 이면 공급자가 보고하지 않았다. 0 은 캐시를 읽지 않은 값이다
     */
    public record Call(int turn, int sequence, Instant endedAt, Long durationMs, Long inputTokens, Long outputTokens,
        Long cacheReadTokens, Instant receivedAt) {
    }
}
