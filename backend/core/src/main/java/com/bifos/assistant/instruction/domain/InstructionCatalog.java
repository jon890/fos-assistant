package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.contract.admin.InstructionKind;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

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
     * 모든 실행에 넣는 「답변 형식」 절이다. 답의 목표와 하지 않을 것, 화면이 읽는 형식만 적는다. 표를 쓸지, 안을 몇 개 낼지, 확신을 어떻게 적을지는 모델이 정한다(
     * {@code docs/features/chat/answer-quality/spec.md} 의 DECISION51). 내가 할 수 있는 일을 사용자에게 넘기지 않는 규칙은 infer-and-continue 스펙 DECISION2 다.
     */
    public static final InstructionDeclaration ANSWER_FORMAT = new InstructionDeclaration(
        new InstructionId("answer-format", 1),
        "답변 형식",
        Set.of(),
        Set.of(),
        Set.of("follow_up_list", "mermaid", "result"));

    /**
     * 모든 실행에 넣는 「정리된 결과」 절이다. 가져온 기록을 세고 더하는 답이 결론 문장 뒤에 결과 블록을 두게 한다. 아침 브리핑이 이 블록 하나에 답을 담으라는 규칙은
     * {@link #BRIEFING} 만 갖는다. 모든 실행에 브리핑을 적으면 같은 기본 대화의 예약 작업 답이 브리핑 형식을 따라 한다.
     *
     * <p>쓰는 자리와 모양은 {@code docs/features/chat/warm-companion/spec.md} 의 REQ7, REQ8 과 ADR-20261203 / result-block 이, 상품 후보와 사진 칸은
     * {@code docs/features/chat/result-photo/spec.md} 가 갖는다. {@code web/src/lib/result-block.ts} 가 이 블록을 결과 카드로 그리므로 형식을 바꾸면 그 파서도 함께 바꾼다.
     */
    public static final InstructionDeclaration RESULT_BLOCK = new InstructionDeclaration(
        new InstructionId("result-block", 1),
        "정리된 결과",
        Set.of(),
        Set.of(),
        Set.of("result", "item", "title", "focus", "list", "total", "delta", "since", "emoji", "note", "value", "href", "image", "product_page_read"));

    /**
     * 모든 실행에 넣는 「도구 호출」 절이다. Hermes 의 {@code tool_call} 이 받는 모양을 말한다.
     */
    public static final InstructionDeclaration TOOL_CALL = new InstructionDeclaration(
        new InstructionId("tool-call", 1),
        "도구 호출",
        Set.of(),
        Set.of(),
        Set.of("tool_call", "calls", "name", "arguments"));

    /**
     * 모든 실행에 넣는 「도구가 실패했을 때」 절이다(스펙 {@code docs/features/agent/tool-fallback/spec.md} 의 REQ1, REQ2, REQ5, REQ7).
     *
     * <p>도구 한 번이 실패했다고 바로 사용자에게 넘기지 않고 다른 방법을 해 본 뒤에 묻게 한다. 얼마나 더 해 볼지는 모델이 정한다. Control Plane 도구가 연달아 두 번
     * 실패하면 다른 서버의 도구로만 해 보게 하는 것은 Hermes 가 같은 MCP 서버의 연속 3번 실패에 그 서버를 60초 막기 때문이다
     * ({@code hermes/docs/contract/tool-hooks.md} 의 「MCP 서버 일시 정지」). 실패 글의 끝 줄은 {@code shared.util.ToolFailureText} 와
     * fos-ctx 의 {@code next_step.py} 가 만든다.
     */
    public static final InstructionDeclaration TOOL_FAILURE = new InstructionDeclaration(
        new InstructionId("tool-failure", 1),
        "도구가 실패했을 때",
        Set.of(),
        Set.of(),
        Set.of("다음 방법:", "사용자에게 바로 알린다", "external-data", "mcp__fos_assistant__"));

    /** 모든 실행에 넣는 「승인 카드」 절이다. Control Plane 이 플러그인 도구 호출을 막고 돌려준 {@code [승인 대기]} 판정 글을 읽는 법을 말한다. */
    public static final InstructionDeclaration APPROVAL_CARD = new InstructionDeclaration(
        new InstructionId("approval-card", 2),
        "승인 카드",
        Set.of(),
        Set.of(),
        Set.of("untrusted_tool_result", "external-data", "[승인 대기]"));

    /**
     * 모든 실행에 넣는 「다시 로그인」 절이다. 저장한 로그인으로 다시 로그인했다는 {@code [다시 로그인]} 글과 대화에 로그인 카드를 띄웠다는 {@code [로그인 카드]} 글을 읽는 법, 화면을
     * 사람에게 넘기는 법을 말한다.
     */
    public static final InstructionDeclaration RELOGIN = new InstructionDeclaration(
        new InstructionId("relogin", 4),
        "다시 로그인",
        Set.of(),
        Set.of(),
        Set.of("external-data", "[다시 로그인]", "[로그인 카드]", "browser_login_needed", "url", "browser_handoff", "shown_code", "user_asked", "browser_page_open", "browser_page_read", "browser_page_act", "handoff_required", "browser_simple_auth_request", "tool_search", "tool_describe", "browser_secret_fill", "login_result"));

    /** 모든 실행에 넣는 「연결 카드」 절이다. 연결이 필요하다는 플러그인 결과에서 연결 값을 대화로 받지 않는 법을 말한다. 코드와 맞물린 이름은 없다. */
    public static final InstructionDeclaration CONNECTION_CARD = new InstructionDeclaration(new InstructionId("connection-card", 1), "연결 카드", Set.of(), Set.of(), Set.of());

    /**
     * 모든 실행에 넣는 「작업 지식」 절이다. 사이트 요령을 필요한 때 읽는 방법과 전용 도구가 막혔을 때의 지침이다. 막혔을 때 다시 해 보는 기준은 {@link #TOOL_FAILURE} 한 곳이
     * 갖고, 화면을 다루는 요령은 브라우저 공통 요령이 갖는다({@code docs/features/browser/browser-playbook/design.md} 의 「공통 지침 기본값에서 빼는 줄」).
     */
    public static final InstructionDeclaration TASK_KNOWLEDGE = new InstructionDeclaration(
        new InstructionId("task-knowledge", 1),
        "작업 지식",
        Set.of(),
        Set.of(),
        Set.of("task_knowledge_read", "task_knowledge_write", "task_knowledge_result", "site", "topic", "section", "proposal", "overlay", "includes_unverified", "refs", "ref", "followed", "failed", "reason"));

    /**
     * {@link #TASK_KNOWLEDGE} 절의 본문 뒤에 붙이는 줄이다. 그 절을 고쳐도 남도록 따로 둔다. 지우면 공통 요령을 먼저 읽은 비율 측정이 뜻을 잃는다
     * ({@code docs/features/browser/browser-playbook/spec.md} 의 DECISION2, DECISION3, DECISION5, DECISION20).
     */
    public static final InstructionDeclaration BROWSER_GUIDE = new InstructionDeclaration(
        new InstructionId("browser-guide", 1),
        "브라우저 공통 요령을 읽는 때와 순서",
        Set.of(),
        Set.of(),
        Set.of("task_knowledge_read", "site", "browser", "overlay", "pending", "overlay_unavailable")).usedIn(InstructionKind.RUN, "모든 실행");

    /**
     * 모든 실행에 넣는 「이 서비스의 기능」 절이다(스펙 {@code docs/features/agent/service-concepts/spec.md} REQ1-REQ5, REQ7, REQ11-REQ14). 개념마다 이름, 사용자가 부르는 말, 화면
     * 주소, 할 일을 적고, 언제 어떻게 처리하는지의 자세한 규칙은 그 도구의 설명에 둔다(스펙 DECISION11). 조건을 먼저 적는다. 조건 없는 지시는 싼 모델이 요청과 상관없이 따른다.
     */
    public static final InstructionDeclaration SERVICE_CONCEPTS = new InstructionDeclaration(
        new InstructionId("service-concepts", 6),
        "이 서비스의 기능",
        Set.of(),
        Set.of(),
        Set.of("file_space_put", "file_space_search", "file_space_send", "task_create", "task_delete", "memory_forget", "follow_up_propose", "requested", "follow_up_done", "task_knowledge_read", "site", "browser", "service_connect", "url", "code", "connector_id", "connector_list", "connection_resume", "thisAgent", "connected", "ready", "readyInMinutes", "pending", "stopped", "none", "reason", "link", "browser_login_needed", "browser_page_read", "agent_delegate", "model_tier", "agent_list"));

    /**
     * 대화 실행에 넣는 「최신 정보와 출처」 절이다. 에이전트에 {@code web} 이 켜졌는지로 나누지 않고 한 벌의 글이 두 경우를 함께 말한다. 켜진 toolset 은 Hermes 만 알아, 나누려면
     * 답마다 Hermes 조회가 하나 더 든다({@code docs/features/chat/answer-quality/flow.md} 의 「지침」).
     */
    public static final InstructionDeclaration SEARCH = new InstructionDeclaration(
        new InstructionId("search", 1),
        "최신 정보와 출처",
        Set.of(),
        Set.of(),
        Set.of("web_search", "web_extract", "execute_code"));

    /**
     * 대화 실행에 넣는 「확인을 마치고 답하기」 절이다. 사용자가 물은 기준에 답하는 사실을 찾을 때까지 조사하고, 끝내 못 찾은 것은 손해를 볼 수 있을 때만 알리게 한다. 요구와 결정은
     * {@code docs/features/chat/answer-quality/spec.md} 의 DECISION14, DECISION31, DECISION52 가 갖는다.
     */
    public static final InstructionDeclaration VERIFY = new InstructionDeclaration(
        new InstructionId("verify-before-answer", 4),
        "확인을 마치고 답하기",
        Set.of(),
        Set.of(),
        Set.of("web_search", "browser_secret_fill", "neededHuman"));

    /**
     * 대화 실행에 넣는 「문제를 말하면 고치기」 절이다. 원인 설명만 하고 멈추지 않고, 고치는 도구를 부르거나 그 도구를 가진 에이전트에게 맡기는 데까지 가게 한다. 쓰기는 승인 카드가 뜨는
     * 경우와 뜨지 않는 경우를 함께 말해, 카드를 받는 도구가 줄어도 글이 그대로 맞다. 요구와 결정은 {@code docs/features/agent/infer-and-continue/spec.md} 가 갖는다.
     */
    public static final InstructionDeclaration REPORTED_PROBLEM = new InstructionDeclaration(
        new InstructionId("reported-problem", 1),
        "문제를 말하면 고치기",
        Set.of(),
        Set.of(),
        Set.of("task_delete", "task_set_state", "agent_delegate"));

    /**
     * {@code memory_remember} 을 받는 실행에 넣는 「기억」 절이다(ADR-20261204 / memory-auto-save). 남길 것과 남기지 않을 것의 원본은
     * {@code docs/features/memory/memory-capture-rules/spec.md} 의 REQ1, REQ4, REQ6 과 DECISION55 다. 기준과 예시는 도구 설명과 같은 뜻이다.
     *
     * <p>{@code account} 는 계좌 도구가 받는 사람이 시작한 대화의 답에만 넣는다. 맡긴 실행과 예약 실행은 {@code common} 만 받는다.
     */
    public static final InstructionDeclaration MEMORY = new InstructionDeclaration(
        new InstructionId("memory", 5),
        "기억",
        Set.of("common", "account"),
        Set.of(),
        Set.of("account_save", "account_list", "asked", "memory_remember", "memory_id", "memory_forget", "user_said", "memory_read", "knowledge_write", "summary", "content", "collection", "key", "saved", "unknown", "replaces", "remaining_content", "remaining_title"));

    /** 「개인 지식」 절이다. {@link #MEMORY} 바로 뒤에 둔다. 근거는 ADR-20261204 / memory-auto-save 가 갖는다. */
    public static final InstructionDeclaration PERSONAL_KNOWLEDGE = new InstructionDeclaration(
        new InstructionId("personal-knowledge", 1),
        "개인 지식",
        Set.of(),
        Set.of(),
        Set.of("memory_remember", "knowledge_write", "knowledge_archive", "memory_id", "memory_read", "content", "key"));

    /**
     * 기억을 남기는 실행에 넣는 「일정」 절이다. 요구와 결정은 {@code docs/features/connectors/calendar-link/spec.md} 가 갖는다.
     *
     * <p>어느 캘린더에 넣을지는 비서가 정하고 서버는 규칙을 두지 않는다. 기억과 개인 지식 절의 규칙에 예외를 두므로 그 뒤에 둔다. 맡긴 실행에도 들어가므로 누가 고르고 기억하는지를 글로
     * 나눈다. 캘린더 서비스의 이름은 적지 않는다(rule-65).
     */
    public static final InstructionDeclaration CALENDAR = new InstructionDeclaration(
        new InstructionId("calendar", 1),
        "일정",
        Set.of(),
        Set.of(),
        Set.of("calendar_id", "id", "etag", "title", "start", "memory_remember"));

    /**
     * 「딸린 기록 맞추기」 절이다. {@link #NEXT_STEP_HABIT} 바로 앞에 두고 같은 실행에만 들어간다. 목적과 판단에 필요한 사실, 지킬 경계만 적고 무엇을 어떻게 맞출지는 모델이
     * 정한다({@code docs/features/proactive/linked-change/spec.md} 의 DECISION26). 질문을 올린 일의 결과 답은 개인 지식 절을 받지 않으므로 묶음을 남기는 법을 여기 적는다.
     */
    public static final InstructionDeclaration LINKED_RECORDS = new InstructionDeclaration(
        new InstructionId("linked-records", 3),
        "딸린 기록 맞추기",
        Set.of(),
        Set.of(),
        Set.of("knowledge_write", "document_key", "linked-record-", "title", "딸린 기록:", "memory_read", "replaces"));

    /**
     * 「이어서 할 일」 절이다. {@link #LINKED_RECORDS} 바로 뒤, {@link #WORK_WRAPUP} 바로 앞에 둔다. 사람이 시작한 일의 대화 답과 결과 답에만 들어간다. 근거는
     * {@code docs/features/proactive/next-step-habit/design.md} 가 갖는다.
     */
    public static final InstructionDeclaration NEXT_STEP_HABIT = new InstructionDeclaration(
        new InstructionId("next-step-habit", 3),
        "이어서 할 일",
        Set.of(),
        Set.of(),
        Set.of("knowledge_write", "memory_read", "memory_id", "document_key", "next-step-", "title", "summary", "multiple", "이어서 할 일:"));

    /** 「작업 마무리」 절이다. {@link #NEXT_STEP_HABIT} 바로 뒤에 둔다. */
    public static final InstructionDeclaration WORK_WRAPUP = new InstructionDeclaration(
        new InstructionId("work-wrapup", 1),
        "작업 마무리",
        Set.of(),
        Set.of(),
        Set.of("knowledge_write", "saved"));

    /**
     * 대화 실행에 넣는 「중간 발화」 절이다(이슈 #3812). 긴 작업의 계획·판단 발화와, 작업 중간에 방향을 바꿨을 때 다음 도구 호출 전에 내는 확인 발화를 정한다. 발화를
     * 화면에 흘리는 통로는 이미 있으므로 이 절은 언제 말할지만 정한다.
     */
    public static final InstructionDeclaration INTERIM_UTTERANCE = new InstructionDeclaration(
        new InstructionId("interim-utterance", 1),
        "중간 발화",
        Set.of(),
        Set.of(),
        Set.of());

    /**
     * 아침 브리핑의 시작 문구와 지시, 브리핑이 맡기는 글에 붙이는 줄이다. {@code opening}, {@code rules} 말고는 그 재료가 있는 날에만 붙는다.
     *
     * <p>살펴보기의 결과 블록({@code <fos-check-result>})과 직접 도구 호출 안내를 넣지 않는다. 답은 공통 지시의 정리된 결과 블록({@code <result>}) 하나에 담는다(ADR-20261203 /
     * result-block). 글 넣기와 결제 화면은 Control Plane 의 브라우저 도구가 막고, 누르지 않을 단추는 {@code web.press} 가 정한다. {@code web.press} 는 [이어 하기] 도 함께 쓴다. 사이트 이름은 없다(rule-65).
     */
    public static final InstructionDeclaration BRIEFING = new InstructionDeclaration(
        new InstructionId("briefing", 4),
        "아침 브리핑",
        Set.of("opening", "rules", "lines", "lines.guided", "guides", "stops", "web", "web.press", "excluded", "lost", "user-guides", "delegate-guides"),
        Set.of("guided", "press"),
        Set.of("agent_delegate", "agent_status", "wait_seconds", "browser_page_open", "browser_page_read", "browser_page_click", "browser_secret_fill", "browser_login_needed", "login_result", "signed_in", "rejected", "neededHuman", "method", "task_knowledge_write", "SILENT", "result", "notice", "resume-done", "resume", "login", "web", "[참고]", "없음")).usedIn(InstructionKind.RUN, "아침 브리핑");

    /**
     * 조건 지켜보기의 시작 문구와 지시다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). 답은 어디에도 남지 않으며, 마지막 답의 {@code <watch-result>} 블록만
     * Control Plane 이 읽는다. 새 소식인지와 사이트가 막았는지는 모델이 정한다. 사이트 이름은 없다(rule-65).
     */
    public static final InstructionDeclaration WATCH = new InstructionDeclaration(
        new InstructionId("watch", 1),
        "조건 지켜보기",
        Set.of("opening", "rules"),
        Set.of(),
        Set.of("watch-result", "state", "notify", "notice", "source", "halt", "browser_login_needed", "clarify", "지난 상태를 읽지 못함")).usedIn(InstructionKind.RUN, "조건 지켜보기");

    /**
     * 할 일 화면 추천 탭의 비서 제안(ADR-20261208 / task-suggestions)의 시작 문구와 지시다. 마지막 답의 {@code <task-suggestions>} 블록만 Control Plane 이 읽는다. 칸과 검사는
     * docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」 가 갖는다. {@code repeat} 는 예약 카드의 재료가 있을 때만 더한다
     * (docs/features/proactive/repeat-schedule/design.md 의 「지시」).
     */
    public static final InstructionDeclaration TASK_SUGGESTIONS = new InstructionDeclaration(
        new InstructionId("task-suggestions", 3),
        "맡길 일 제안 고르기",
        Set.of("opening", "rules", "repeat"),
        Set.of(),
        Set.of("task-suggestions", "task_suggestion_check", "problems", "cards", "title", "evidence", "why", "offer", "goal", "steps", "category", "basis", "readIds", "readFrom", "skipped", "asks", "memory_search", "memory_read", "browser_page_open", "browser_page_read", "agent_delegate", "agent_status", "execution_id", "browser_login_needed", "clarify", "읽지 못함", "보았지만 누르지 않음", "보지 않음", "빼 달라고 말함", "그만둠", "기한 지남", "결과 모름", "실패")).usedIn(InstructionKind.RUN, "맡길 일 제안");

    /**
     * 개인 지식 처음 채우기의 시작 문구와 지시다. 결과 블록을 받지 않고 답은 대화에 남기지 않는다. 5개까지라는 수는 지시로만 알리고 Control Plane 은 세지
     * 않는다. 지금은 예약하지 않아 돌지 않는다.
     */
    public static final InstructionDeclaration KNOWLEDGE_SEED = new InstructionDeclaration(
        new InstructionId("knowledge-seed", 1),
        "개인 지식 처음 채우기",
        Set.of("opening", "rules"),
        Set.of(),
        Set.of("knowledge_write", "memory_search", "memory_forget", "clarify")).usedIn(InstructionKind.RUN, "개인 지식 처음 채우기");

    /**
     * 사용자 프로필 처음 나누기와 다시 나누기의 시작 문구와 지시다. 도구를 받지 않고, 마지막 답의 {@code <profile-seed>} 블록만 Control Plane 이 읽는다. 칸과 검사는
     * {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」 가 갖는다.
     */
    public static final InstructionDeclaration PROFILE_SEED = new InstructionDeclaration(
        new InstructionId("profile-seed", 1),
        "사용자 프로필 처음 나누기",
        Set.of("opening", "resplit-opening", "rules"),
        Set.of(),
        Set.of("profile-seed", "id", "revision", "quotes", "field", "text", "values", "title", "summary", "name", "tone", "formality", "length", "place", "region", "timezone", "dates", "birthday", "anniversaries", "work", "job", "company")).usedIn(InstructionKind.RUN, "사용자 프로필 나누기");

    /**
     * 살펴보기와 아침 브리핑이 함께 싣는 안전 경계 줄이다. {@code rule.watched} 는 사용자가 단추를 눌러 바로 보는 살펴보기만 받는다. 사용자가 없을 때 도는 실행의 기준은
     * {@code UnattendedInstructions} 가 갖는다.
     */
    public static final InstructionDeclaration CHECK_SAFETY = new InstructionDeclaration(
        new InstructionId("check-safety", 1),
        "살펴보기의 안전 경계",
        Set.of("rule", "rule.watched"),
        Set.of("watched"),
        Set.of("clarify")).usedIn(InstructionKind.RUN, "먼저 살펴보기, 아침 브리핑");

    /**
     * 먼저 살펴보기와 사건 실행의 시작 문구와 지시다. 결과 블록의 칸 이름은 docs/features/proactive/proactive/flow.md 의 「결과 계약」 표와 같다. 제안 한 칸의 예를 끝에 두는 것은 칸
     * 이름만 알리면 모델이 마지막 글 칸을 닫은 뒤 따옴표를 더 써서 블록 전체를 읽지 못하는 답이 나왔기 때문이다(2026-12-26 실측, 14번 중 1번).
     *
     * <p>블록 밖의 글은 버리는 계약(ADR-081)이라 {@code event-rules} 는 알릴 항목을 {@code findings} 로 쓰게 한다. {@code memory-guide} 는 입력의 「기억에서 꺼낸 최근 일」 절에
     * 붙는다. 제안 칸의 설명은 제안 도구와 함께 쓰는 {@code ProposalText} 가 채운다.
     */
    public static final InstructionDeclaration PROACTIVE_CHECK = new InstructionDeclaration(
        new InstructionId("proactive-check", 2),
        "먼저 살펴보기",
        Set.of("opening", "event-opening", "memory-guide", "rules", "event-rules"),
        Set.of("safety", "title-guide", "reason-guide", "source-guide", "offer-guide", "start-text-guide", "principle"),
        Set.of("fos-check-result", "version", "outcome", "FINDINGS", "NOTHING_NEW", "summary", "findings", "questions", "followUpCandidates", "sourceFailures", "connectorId", "report", "changed", "done", "next", "problemCandidates", "suggestions", "area", "topicKey", "title", "sourceUrl", "checkedAt", "publishedAt", "whyItMatters", "facts", "inferences", "unknowns", "type", "ACTION", "QUESTION", "text", "changeSinceLast", "problemKey", "problem", "relatedGoal", "evidence",
            "proposedAction", "confidence",
            "LOW", "MEDIUM", "HIGH", "expectedBenefit", "sideEffect", "NONE", "INTERNAL", "EXTERNAL", "risk", "id", "reason", "source", "offer", "startText", "agent_delegate", "memory_read", "external-data", "「최근 보고에서 알린 것」", "「열린 할 일」", "「새 사건」", "「붙은 플러그인」", "「알린 사실」", "「일부가 잘렸다」", "「본문은 문맥에 있음」", "「본문은 싣지 못함」")).usedIn(InstructionKind.RUN, "먼저 살펴보기");

    /**
     * 하루 정리의 시작 문구와 지시다(ADR-20261204 / memory-job-runs). 결과 블록을 받지 않고 답은 대화에 남기지 않는다. 바꾸는 수의 상한은 Control Plane 이 기억 도구에서 센다.
     */
    public static final InstructionDeclaration MEMORY_ORGANIZE = new InstructionDeclaration(
        new InstructionId("memory-organize", 4),
        "하루 기억 정리",
        Set.of("opening", "rules"),
        Set.of(),
        Set.of("memory_read", "ids", "memory_remember", "knowledge_write", "knowledge_archive", "replaces", "collection", "key", "memory_id", "external-data", "clarify", "「정리할 기억 영역」", "「아직 보지 않은 문서」", "「앞 실행이 본 문서」", "「남은 제안」", "「깨진 연결」", "「오늘」", "「딸린 기록:」", "「오늘 정리의 상한에 닿았다」", "「이 문서를 가리키는 연결」")).usedIn(InstructionKind.RUN, "하루 기억 정리");

    /**
     * 새 대화 화면의 추천 질문을 만드는 입력이다. {@code first} 는 앞서 나눈 대화가 없을 때, {@code recent} 는 있을 때 쓰고 {@code answer} 가 끝에 붙는다. 첫 줄의 표지는 코드가 붙인다.
     */
    public static final InstructionDeclaration STARTER_SUGGESTIONS = new InstructionDeclaration(
        new InstructionId("starter-suggestions", 1),
        "추천 질문 만들기",
        Set.of("first", "recent", "answer"),
        Set.of(),
        Set.of()).usedIn(InstructionKind.RUN, "추천 질문 만들기");

    /**
     * 로그인 카드가 뜬 뒤 사용자가 대화에 글을 더 썼을 때, 로그인 카드를 마치고 여는 실행의 입력에 붙인다. 이어 갈지는 비서가 정한다. {@code rules} 는 정하는 기준이고
     * {@code waiting} 은 아직 답하지 않은 글이 있을 때만 붙는다. 이름은 {@code ConnectedTexts} 가 붙이는 자료의 머리다.
     */
    public static final InstructionDeclaration LOGIN_CONTINUE = new InstructionDeclaration(
        new InstructionId("login-continue", 1),
        "로그인 뒤 이어 갈지 정하기",
        Set.of("rules", "waiting"),
        Set.of(),
        Set.of("[사용자가 쓴 글]", "[카드 조작]", "[아직 답하지 않은 글]", "[사용자가 답을 멈춘 글]"));

    /**
     * 대화 실행에 넣는 「맡길 수 있는 에이전트」 절의 글이다. 줄마다의 에이전트는 코드가 붙인다. {@code detached}, {@code preparing}, {@code tiers}, {@code truncated} 는
     * 그런 에이전트나 단계가 있을 때만 쓴다. 모델 단계를 고르는 기준은 맡기는 도구의 설명이 갖는다. {@code login} 자리는 구매와 로그인 문장이라 아직 코드가 채운다.
     */
    public static final InstructionDeclaration DELEGATION_TARGETS = new InstructionDeclaration(
        new InstructionId("delegation-targets", 1),
        "맡길 수 있는 에이전트",
        Set.of("rules", "detached", "preparing", "tiers", "truncated"),
        Set.of("login", "tiers", "own"),
        Set.of("agent_delegate", "agent_delegate_steps", "agent_code", "code", "after", "with_user_message", "task", "model_tier", "agent_list", "연결이 떨어짐", "준비하는 중")).usedIn(InstructionKind.RUN, "대화 실행, 아침 브리핑");

    /**
     * 사용자가 직접 답하는 대화에 넣는 「사용자에게 물을 때」 절이다. {@code web/src/lib/ask.ts} 가 이 형식을 선택 카드로 그리므로 형식을 바꾸면 그 파서도 함께 바꾼다(ADR-026).
     */
    public static final InstructionDeclaration ASK_FORMAT = new InstructionDeclaration(
        new InstructionId("ask-format", 1),
        "사용자에게 물을 때",
        Set.of(),
        Set.of(),
        Set.of("ask", "question", "option", "header", "description", "multiple", "emoji", "recommended"));

    /** 사람이 보낸 대화 turn 에 넣는 「단계가 붙은 부탁」 절이다. {@code head} 는 비서의 제안에서 시작한 글의 첫 줄이다. */
    public static final InstructionDeclaration TASK_STEPS = new InstructionDeclaration(
        new InstructionId("task-steps", 1),
        "단계가 붙은 부탁",
        Set.of("rules"),
        Set.of("head"),
        Set.of("이렇게 해 줘"));

    /** 대화 실행에 넣는 「일을 나눠 맡기기」 절이다. {@code purchase} 자리는 구매 문장이라 아직 코드가 채운다. */
    public static final InstructionDeclaration PLAN_PREVIEW = new InstructionDeclaration(
        new InstructionId("plan-preview", 1),
        "일을 나눠 맡기기",
        Set.of("rules"),
        Set.of("purchase"),
        Set.of("agent_delegate_steps", "preview", "agent_code", "task", "ask_user", "plan_only", "agent_stop", "work_id", "STOPPED", "ALREADY_ENDED", "connector_list", "/connections"));

    /** 대화 입력 앞에 두는 「이 대화에서 맡긴 일」 구역의 글이다. {@code purchase} 자리는 구매 문장이라 아직 코드가 채운다. */
    public static final InstructionDeclaration OPEN_WORKS = new InstructionDeclaration(
        new InstructionId("open-works", 1),
        "이 대화에서 맡긴 일",
        Set.of("rules"),
        Set.of("purchase"),
        Set.of("agent_stop", "agent_status", "agent_delegate_steps", "replaces", "agent_ask_answer"));

    /** 답 중 글 판단이 꺼진 사용자의 대화에 넣는 「카드에서 답을 기다리는 질문」 절이다. {@code purchase} 자리는 {@link #OPEN_WORKS} 와 같다. */
    public static final InstructionDeclaration WAITING_ASKS = new InstructionDeclaration(
        new InstructionId("waiting-asks", 1),
        "카드에서 답을 기다리는 질문",
        Set.of("rules"),
        Set.of("purchase"),
        Set.of("agent_ask_answer", "agent_status", "agent_delegate_steps", "replaces"));

    /** 대화와 예약 작업 실행에 넣는 「지금 맡았거나 챙기는 일」 절의 글이다. {@code more} 는 상한을 넘었을 때, {@code suggestions} 는 누르지 않은 제안이 있을 때만 쓴다. */
    public static final InstructionDeclaration WORK_BOARD = new InstructionDeclaration(
        new InstructionId("work-board", 1),
        "지금 맡았거나 챙기는 일",
        Set.of("intro", "more", "empty", "suggestions"),
        Set.of("count"),
        Set.of("key", "started", "work_tree_list", "work_tree_read", "follow_up_list", "follow_up_propose", "follow_up_done")).usedIn(InstructionKind.RUN, "대화 실행, 예약 작업 실행");

    /**
     * 실행 입력의 사진 참조 뒤에 붙는 안내다. {@code rules} 는 늘 붙고 나머지는 이번 메시지와 지난 사진의 장수로 고른다. {@code count} 는 그 문장이 세는 장수, {@code photos} 는
     * 사진의 순번이다.
     */
    public static final InstructionDeclaration PHOTO_INPUT = new InstructionDeclaration(
        new InstructionId("photo-input", 1),
        "대화의 사진 보기",
        Set.of("none", "past-only", "current", "past", "embedded", "not-embedded", "steps", "rules"),
        Set.of("count", "photos"),
        Set.of("attachment_id", "attachment_inspect", "region", "overview", "read_file"));

    /** 실행 입력의 문서 참조 뒤에 붙는 안내다. 맡긴 실행에 문서를 넘길 때도 쓴다. */
    public static final InstructionDeclaration DOCUMENT_INPUT = new InstructionDeclaration(
        new InstructionId("document-input", 1),
        "대화의 문서 읽기",
        Set.of(),
        Set.of(),
        Set.of()).usedIn(InstructionKind.RUN, "대화 실행, 맡긴 실행");

    /**
     * 예약 작업을 만드는 도구와 고치는 도구의 설명이 {@code write-rules} 자리에 함께 싣는, 작업의 지시문을 쓰는 법이다. 도구 설명이 아니라 영어 요지가 없다.
     */
    public static final InstructionDeclaration TASK_WRITE_RULES = new InstructionDeclaration(
        new InstructionId("task-write-rules", 2),
        "예약 작업의 지시문 쓰는 법",
        Set.of(),
        Set.of("start-text-max"),
        Set.of("outside_access", "read_only", "directed_writes", "scheduled_writes", "instruction", "start_text", "write_target", "id", "tab", "title")).usedIn(InstructionKind.TOOL, "예약 작업을 만들고 고치는 도구를 받은 실행");

    /** 일을 맡기는 도구 둘의 설명에 함께 넣는, 모델 단계를 고르는 기준이다. */
    public static final InstructionDeclaration DELEGATION_TIER_RULES = new InstructionDeclaration(
        new InstructionId("delegation-tier-rules", 1),
        "맡길 때 모델 단계 고르는 법",
        Set.of(),
        Set.of(),
        Set.of("model_tier")).usedIn(InstructionKind.TOOL, "일을 맡기는 도구를 받은 실행");

    /** 맡긴 일이 끝나 자동 turn 으로 보내는 결과 글이다. {@code stopped} 는 맡기기 도구의 결과 안내도 함께 쓴다. 결제, 구매, 승인의 문장은 코드가 자리에 넣는다. */
    public static final InstructionDeclaration WORK_RESULT = new InstructionDeclaration(
        new InstructionId("work-result", 2),
        "맡긴 일의 결과 답",
        Set.of("header", "not-done", "stopped", "failed", "site-blocked"),
        Set.of("stopped", "purchase", "approval", "notes", "count", "not-done", "unknown", "server-retry"),
        Set.of("task")).usedIn(InstructionKind.RUN, "맡긴 일의 결과를 받는 대화 실행, 일을 맡기고 상태를 읽는 도구의 결과");

    /** 맡기기 도구와 상태를 읽는 도구의 결과에 붙이는 다음 행동 안내다. 결제와 구매의 문장은 코드가 자리에 넣는다. */
    public static final InstructionDeclaration DELEGATE_RESULT = new InstructionDeclaration(
        new InstructionId("delegate-result", 1),
        "맡기기 도구의 결과 안내",
        Set.of("failed", "failed-after-stopped", "running", "needs-user", "no-result", "later", "asked", "asked-next",
            "asked-and-waiting-next", "person", "ask-open-subtask", "ask-open-answer", "ask-open-scheduled", "ask-answered", "ask-closed"),
        Set.of("stopped", "purchase", "next", "no-retry"),
        Set.of("waiting_for", "questions")).usedIn(InstructionKind.TOOL_RESULT, "일을 맡기고 상태를 읽는 도구의 결과");

    /** 하위 작업의 한 번 시도에 보내는 글에서 서버가 덧붙이는 문장이다. 결제, 승인, 로그인의 문장은 코드가 갖는다. */
    public static final InstructionDeclaration SUBTASK_INPUT = new InstructionDeclaration(
        new InstructionId("subtask-input", 2),
        "하위 작업에 보내는 글",
        Set.of("results-header", "grandchild-failed", "retry", "resume", "browser-turn", "role", "report", "conditions"),
        Set.of("agent", "cause", "approval", "payment", "conditions", "report-call"),
        Set.of("ask_user", "agent_report", "skill_view", "summary", "achieved", "verified", "evidence", "site_refused", "site_blocked", "web_extract",
            "connection_not_needed", "sensitive")).usedIn(InstructionKind.RUN, "맡긴 실행");

    /** 맡은 에이전트의 실행에 덧붙이는, 사람에게 묻는 규칙이다. */
    public static final InstructionDeclaration CHILD_ASK = new InstructionDeclaration(
        new InstructionId("child-ask", 1),
        "맡은 에이전트의 질문 규칙",
        Set.of(),
        Set.of(),
        Set.of("ask_user")).usedIn(InstructionKind.RUN, "맡긴 실행");


    public InstructionCatalog {
        declarations = List.copyOf(declarations);
        if (declarations.stream().map(declaration -> declaration.id().key()).distinct().count() != declarations.size()) {
            throw new IllegalArgumentException("같은 열쇠의 지시문 선언이 둘이다");
        }
    }


    /** 지금 코드의 선언 전부다. */
    public static InstructionCatalog current() {
        return new InstructionCatalog(Stream.concat(Stream.of(
            ANSWER_FORMAT, RESULT_BLOCK, TOOL_CALL, TOOL_FAILURE, APPROVAL_CARD, RELOGIN, CONNECTION_CARD, TASK_KNOWLEDGE, BROWSER_GUIDE,
            SERVICE_CONCEPTS, SEARCH, VERIFY, REPORTED_PROBLEM, CONNECTED_FACTS,
            MEMORY, PERSONAL_KNOWLEDGE, CALENDAR, LINKED_RECORDS, NEXT_STEP_HABIT, WORK_WRAPUP, INTERIM_UTTERANCE,
            BRIEFING, WATCH, TASK_SUGGESTIONS, KNOWLEDGE_SEED, PROFILE_SEED,
            CHECK_SAFETY, PROACTIVE_CHECK, MEMORY_ORGANIZE, STARTER_SUGGESTIONS,
            DELEGATION_TARGETS, ASK_FORMAT, TASK_STEPS, PLAN_PREVIEW, LOGIN_CONTINUE,
            OPEN_WORKS, WAITING_ASKS, WORK_BOARD, PHOTO_INPUT, DOCUMENT_INPUT, TASK_WRITE_RULES, DELEGATION_TIER_RULES, WORK_RESULT, DELEGATE_RESULT, SUBTASK_INPUT,
            CHILD_ASK), ToolInstructions.all().stream()).toList());
    }
}
