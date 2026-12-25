package com.bifos.assistant.chat.conversation.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 기본 대화에 남는 결과 메시지 하나다. 저장 모양은 {@code docs/features/proactive/check-result-message/design.md} 의
 * 「결과 메시지의 저장 모양」 이 갖는다. 본문은 머리 뒤의 이 값의 JSON 이다.
 *
 * @param v 버전 번호. 지금은 {@link #VERSION} 하나다
 * @param kind {@code CHECK}(살펴보기 결과와 블록이 있는 승인 뒤 이어진 답), {@code CHECK_ANSWER}(승인 뒤 이어진 답에 블록이 없거나 블록에
 * 요약만 있을 때. 줄이 비고 자세히 보기가 답 글이나 요약이다)
 * @param agent 쓸 때의 에이전트 이름표. 에이전트를 지워도 남는다
 * @param lines 바로 보이는 줄의 차례
 * @param rootExecutionId 제안 카드를 붙이는 열쇠. 그 결과를 낸 turn 의 루트 실행 번호다
 * @param detail 자세히 보기의 Markdown
 * @param watch 지켜보기 결과의 작업. 다른 종류는 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RoomResult(int v, String kind, Agent agent, List<Line> lines, Long rootExecutionId, String detail, Watch watch) {


    public static final int VERSION = 1;

    public static final String CHECK = "CHECK";

    public static final String CHECK_ANSWER = "CHECK_ANSWER";

    /** 조건 지켜보기의 새 소식이나 멈춤이다. 단추가 {@link Watch} 를 쓴다. */
    public static final String WATCH = "WATCH";

    public RoomResult {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }


    /** 지켜보기가 아닌 결과다. */
    public RoomResult(int v, String kind, Agent agent, List<Line> lines, Long rootExecutionId, String detail) {
        this(v, kind, agent, lines, rootExecutionId, detail, null);
    }


    /** 같은 값에 자세히 보기만 바꾼다. */
    public RoomResult withDetail(String changed) {
        return new RoomResult(v, kind, agent, lines, rootExecutionId, changed, watch);
    }


    /**
     * 지켜보기 결과 메시지의 단추가 쓰는 값이다.
     *
     * @param taskId 작업의 공개 번호
     * @param checkedAt 확인한 시각
     * @param halted 사이트가 막아 멈췄는가. 그러면 이어서 하기가 없다
     */
    public record Watch(UUID taskId, Instant checkedAt, boolean halted) {
    }

    /** 화면의 {@code AgentIdentity} 와 같은 모양의 이름표다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Agent(String code, String name, String icon, String color) {
    }


    /**
     * 바로 보이는 줄 하나다. 글은 Control Plane 이 만들고 화면은 평문으로만 그린다.
     *
     * @param type {@code CHECKED}, {@code CHECKED_MORE}, {@code FINDING}, {@code FINDING_MORE}, {@code QUESTION},
     * {@code QUESTION_MORE}, {@code SOURCE_FAILURE}, {@code APPROVALS}, {@code SUGGESTIONS}, {@code SHELL}, {@code WATCH_TITLE}, {@code WATCH_NOTICE}, {@code WATCH_STATE}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(String type, String text, Source source, Link link) {
    }

    /** 줄의 아이콘이다. {@code kind} 는 {@code PLUGIN}, {@code WEB}, {@code UNKNOWN}, {@code WARNING} 이다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Source(String kind, String connectorId, String title) {
    }

    /**
     * 줄 끝의 링크다. {@code kind} 는 {@code ORIGINAL}(원문 {@code url}), {@code CONNECTIONS}(연결 화면),
     * {@code APPROVAL}(승인 카드가 있는 대화의 공개 번호 {@code conversationId}), {@code EXECUTION}(이 결과의 루트 실행 기록) 가운데 하나다. 주소는 화면이 종류로 만든다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Link(String kind, String url, String conversationId) {
    }
}
