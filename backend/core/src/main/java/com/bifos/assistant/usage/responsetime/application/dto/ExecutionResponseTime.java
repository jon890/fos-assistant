package com.bifos.assistant.usage.responsetime.application.dto;

import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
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
 * @param tools 이 실행이 부른 도구의 시간
 * @param instructions 런타임에 보낸 지침의 지문과 절별 글자 수. 적지 않은 실행은 null 이다
 */
public record ExecutionResponseTime(
    long executionId, boolean measured, PrepTimes preparation, List<Session> sessions, ToolTime tools, SentInstructions instructions) {

    public ExecutionResponseTime {
        sessions = List.copyOf(sessions);
    }


    /**
     * 준비 시간 칸이다. 모두 밀리초이고 칸 합이 {@code totalMs} 다.
     *
     * @param summaryMs 하루 첫 메시지에서 앞 대화를 요약한 시간. 이 칸을 남기기 전의 실행은 null 이다. 그때는 그 시간이 {@code otherMs} 에 들었다
     */
    public record PrepTimes(
        long waitMs, Long summaryMs, long saveMs, long contextMs, long memoryMs, long tierMs, long otherMs, long totalMs) {
    }

    /**
     * 끝난 도구 호출의 시간이다. Control Plane 이 막아 실행하지 않은 호출은 세지 않는다.
     *
     * @param totalMs 호출마다 걸린 시간의 합. 함께 돈 도구도 각각 더해 실제로 흐른 시간보다 클 수 있다
     * @param unknownCalls 걸린 시간을 몰라 합에서 뺀 호출 수
     */
    public record ToolTime(long totalMs, int unknownCalls) {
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
     * @param reasoningTokens 출력 가운데 추론 토큰. 모르면 null
     * @param cacheReadTokens null 이면 공급자가 보고하지 않았다. 0 은 캐시를 읽지 않은 값이다
     * @param cacheWriteTokens 입력 가운데 캐시에 새로 쓴 토큰. 모르면 null
     * @param describeCalls 이 왕복의 응답이 부른 도구 설명 읽기 수. 모르면 null
     */
    public record Call(int turn, int sequence, Instant endedAt, Long durationMs, Long inputTokens, Long outputTokens,
        Long reasoningTokens, Long cacheReadTokens, Long cacheWriteTokens, Integer describeCalls, Instant receivedAt) {
    }
}
