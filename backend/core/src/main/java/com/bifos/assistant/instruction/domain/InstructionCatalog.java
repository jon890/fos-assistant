package com.bifos.assistant.instruction.domain;

import java.util.List;
import java.util.Set;

/** 이 코드가 쓰는 지시문의 선언 목록이다. 여기 없는 지시문은 읽지 않고, 여기 있는데 DB 에 없는 지시문이 있으면 서버가 뜨지 않는다. */
public record InstructionCatalog(List<InstructionDeclaration> declarations) {

    /**
     * 대화 실행에 넣는 「선택을 바꿀 사실 알리기」 절이다. 요구와 결정은 {@code docs/features/agent/connected-facts/spec.md} 가 갖는다.
     *
     * <p>사람이 연 대화와 거기서 맡긴 하위 실행이 같은 절을 받으므로 구매나 예매 하위 작업에 따로 적지 않는다. 무엇을 읽고 언제 달라진다고 볼지는 모델이 정한다. 서비스 이름,
     * 업무 종류마다의 규칙, 비교 순서를 글에 적지 않는다.
     */
    public static final InstructionDeclaration CONNECTED_FACTS = new InstructionDeclaration(
        new InstructionId("connected-facts", 1),
        "선택을 바꿀 사실 알리기",
        Set.of(),
        Set.of(),
        Set.of("agent_report", "connection_not_needed"));

    /**
     * 아침 브리핑의 시작 문구와 지시, 브리핑이 맡기는 글에 붙이는 줄이다. {@code opening}, {@code rules} 말고는 그 재료가 있는 날에만 붙는다.
     *
     * <p>살펴보기의 결과 블록({@code <fos-check-result>})과 직접 도구 호출 안내를 넣지 않는다. 답은 공통 지시의 정리된 결과 블록({@code <result>}) 하나에 담는다(ADR-20261203 /
     * result-block). 글 넣기와 결제 화면은 Control Plane 의 브라우저 도구가 막고, 누르지 않을 단추는 {@code web.press} 가 정한다. {@code web.press} 는 [이어 하기] 도 함께 쓴다. 사이트 이름은 없다(rule-65).
     */
    public static final InstructionDeclaration BRIEFING = new InstructionDeclaration(
        new InstructionId("briefing", 2),
        "아침 브리핑",
        Set.of("opening", "rules", "lines", "lines.guided", "guides", "stops", "web", "web.press", "excluded", "user-guides", "delegate-guides"),
        Set.of("guided", "press"),
        Set.of("agent_delegate", "agent_status", "wait_seconds", "browser_page_open", "browser_page_read", "browser_login_needed", "task_knowledge_write", "SILENT", "result", "notice", "resume-done", "resume", "login", "web", "[참고]", "없음"));

    /**
     * 조건 지켜보기의 시작 문구와 지시다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). 답은 어디에도 남지 않으며, 마지막 답의 {@code <watch-result>} 블록만
     * Control Plane 이 읽는다. 새 소식인지와 사이트가 막았는지는 모델이 정한다. 사이트 이름은 없다(rule-65).
     */
    public static final InstructionDeclaration WATCH = new InstructionDeclaration(
        new InstructionId("watch", 1),
        "조건 지켜보기",
        Set.of("opening", "rules"),
        Set.of(),
        Set.of("watch-result", "state", "notify", "notice", "source", "halt", "browser_login_needed", "clarify", "지난 상태를 읽지 못함"));

    /**
     * 할 일 화면 추천 탭의 비서 제안(ADR-20261208 / task-suggestions)의 시작 문구와 지시다. 마지막 답의 {@code <task-suggestions>} 블록만 Control Plane 이 읽는다. 칸과 검사는
     * docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」 가 갖는다. {@code repeat} 는 예약 카드의 재료가 있을 때만 더한다
     * (docs/features/proactive/repeat-schedule/design.md 의 「지시」).
     */
    public static final InstructionDeclaration TASK_SUGGESTIONS = new InstructionDeclaration(
        new InstructionId("task-suggestions", 1),
        "맡길 일 제안 고르기",
        Set.of("opening", "rules", "repeat"),
        Set.of(),
        Set.of("task-suggestions", "cards", "title", "evidence", "why", "offer", "goal", "steps", "category", "basis", "readIds", "readFrom", "skipped", "asks", "memory_search", "memory_read", "browser_page_open", "browser_page_read", "agent_delegate", "agent_status", "execution_id", "browser_login_needed", "clarify", "읽지 못함", "보았지만 누르지 않음", "보지 않음", "빼 달라고 말함", "그만둠", "기한 지남", "결과 모름", "실패"));

    /**
     * 개인 지식 처음 채우기의 시작 문구와 지시다. 결과 블록을 받지 않고 답은 대화에 남기지 않는다. 5개까지라는 수는 지시로만 알리고 Control Plane 은 세지
     * 않는다. 지금은 예약하지 않아 돌지 않는다.
     */
    public static final InstructionDeclaration KNOWLEDGE_SEED = new InstructionDeclaration(
        new InstructionId("knowledge-seed", 1),
        "개인 지식 처음 채우기",
        Set.of("opening", "rules"),
        Set.of(),
        Set.of("knowledge_write", "memory_search", "memory_forget", "clarify"));

    /**
     * 사용자 프로필 처음 나누기와 다시 나누기의 시작 문구와 지시다. 도구를 받지 않고, 마지막 답의 {@code <profile-seed>} 블록만 Control Plane 이 읽는다. 칸과 검사는
     * {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」 가 갖는다.
     */
    public static final InstructionDeclaration PROFILE_SEED = new InstructionDeclaration(
        new InstructionId("profile-seed", 1),
        "사용자 프로필 처음 나누기",
        Set.of("opening", "resplit-opening", "rules"),
        Set.of(),
        Set.of("profile-seed", "id", "revision", "quotes", "field", "text", "values", "title", "summary", "name", "tone", "formality", "length", "place", "region", "timezone", "dates", "birthday", "anniversaries", "work", "job", "company"));


    public InstructionCatalog {
        declarations = List.copyOf(declarations);
        if (declarations.stream().map(declaration -> declaration.id().key()).distinct().count() != declarations.size()) {
            throw new IllegalArgumentException("같은 열쇠의 지시문 선언이 둘이다");
        }
    }


    /** 지금 코드의 선언 전부다. */
    public static InstructionCatalog current() {
        return new InstructionCatalog(List.of(CONNECTED_FACTS, BRIEFING, WATCH, TASK_SUGGESTIONS, KNOWLEDGE_SEED, PROFILE_SEED));
    }
}
