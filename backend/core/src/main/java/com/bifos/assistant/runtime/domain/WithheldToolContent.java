package com.bifos.assistant.runtime.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 실행 기록에 원문을 남기지 않는 도구의 이름이다. 원문은 관리자에게도 보이지 않는다.
 *
 * <p>사건 스트림({@code HermesRunEventStream})은 사건 종류마다 이 이름으로 도구 내용을 버린다. 실패한 도구의 오류 요약은 종류와
 * 상관없이 이 도구들 전부에서 남기지 않는다. 오류 글에도 같은 본문이 실릴 수 있기 때문이다(스펙 run-trace REQ6). 두 쪽이 같은
 * 목록을 쓰도록 이름은 여기 한 곳에 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WithheldToolContent {

    /** Memory 본문을 읽는 Control Plane MCP 도구 이름의 끝이다. Hermes 는 서버 이름을 앞에 붙여 보낸다. */
    public static final String MEMORY_READ_TOOL_SUFFIX = McpToolName.MEMORY_READ.wire();

    /** 결과나 인자에 원고 본문이 실릴 수 있는 도구다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> CONTENT_DRAFT_TOOLS = List.of(
        McpToolName.CONTENT_DRAFT_WRITE, McpToolName.CONTENT_DRAFT_READ, McpToolName.CONTENT_DRAFT_PREVIEW, McpToolName.CONTENT_DRAFT_SAVE);

    /** 검색어와 제목도 시작과 끝의 실행 사건에서 가린다. */
    public static final String MEMORY_SEARCH_TOOL_SUFFIX = McpToolName.MEMORY_SEARCH.wire();

    /** 할 일을 다루는 Control Plane MCP 도구(제안, 목록, 끝내기) 이름에 든 글이다. 인자와 결과에 할 일 제목이 실린다. */
    public static final String FOLLOW_UP_TOOL_MARK = "follow_up_";

    /** 기억을 남기는 Control Plane MCP 도구 이름의 끝이다. 인자에 사람에 관한 사실이 실린다(ADR-20261204 / memory-auto-save). */
    public static final String MEMORY_REMEMBER_TOOL_SUFFIX = McpToolName.MEMORY_REMEMBER.wire();

    /** 기억을 지우는 Control Plane MCP 도구 이름의 끝이다. 인자에 지우고 남길 본문이 실린다. */
    public static final String MEMORY_FORGET_TOOL_SUFFIX = McpToolName.MEMORY_FORGET.wire();

    /** 커리어 문서의 종류만 바꾸는 도구다. 인자와 결과로 그 사람이 무슨 문서를 가졌는지 드러난다(docs/features/memory/career-doc-types/design.md 의 「주인과 접근」). */
    public static final List<McpToolName> MEMORY_KIND_TOOLS = List.of(McpToolName.MEMORY_SET_KINDS);

    /** 지식 문서를 쓰는 도구다. 인자에 사용자의 목표와 선호가 실린다(ADR-20261203 / personal-knowledge). 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> KNOWLEDGE_TOOLS = List.of(McpToolName.KNOWLEDGE_WRITE, McpToolName.KNOWLEDGE_ARCHIVE);

    /** 사용자 프로필 도구다. 인자와 결과에 호칭, 생일, 사는 곳, 직업이 실린다(docs/features/memory/user-profile/design.md). 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> USER_PROFILE_TOOLS = List.of(McpToolName.USER_PROFILE_READ, McpToolName.USER_PROFILE_UPDATE);

    /** 저장한 계좌 도구다. 인자와 결과에 예금주, 은행, 별명, 뒤 네 자리가 실린다(docs/features/memory/account-numbers/design.md). 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> ACCOUNT_TOOLS = List.of(McpToolName.ACCOUNT_LIST, McpToolName.ACCOUNT_SAVE, McpToolName.ACCOUNT_CARD);

    /** 사진과 OCR 본문을 다루는 도구다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> MEDIA_OBSERVATION_TOOLS = List.of(McpToolName.LIST_MEDIA_OBSERVATIONS, McpToolName.RECORD_MEDIA_OBSERVATION);

    /** 맡은 에이전트가 무엇을 바꿨는지 남기는 도구다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> REPORT_TOOLS = List.of(McpToolName.AGENT_REPORT);

    /** 맡은 에이전트가 사람에게 묻는 질문 카드 도구와 그 답을 넘기는 도구다. 질문과 답에 사람의 일정, 결제, 가족 정보가 들어 있다. 질문 칸은 암호화해 둔다. */
    public static final List<McpToolName> ASK_TOOLS = List.of(McpToolName.ASK_USER, McpToolName.AGENT_ASK_ANSWER);

    /** 넘기기 도구다. 인자에 사람의 주문서와 주문 내역(상품, 금액, 주문 시각)이 들어 있다(docs/features/connectors/payment-handoff/design.md). 옛 이름 {@code payment_handoff} 는 지난 실행 기록 때문에 둔다. */
    public static final List<McpToolName> PAYMENT_TOOLS = List.of(McpToolName.BROWSER_HANDOFF, McpToolName.PAYMENT_HANDOFF, McpToolName.PAYMENT_ORDERS_REPORT);

    /**
     * 「내 브라우저」 의 탭 도구다. 결과와 인자에 탭 제목과 주소, 화면 글, 넣을 글, 화면 사진의 캐시 경로가 들어 있다(docs/features/browser/agent-browser/spec.md 의
     * REQ8). 도구 줄에는 서버가 적은 사이트 이름이나 간편인증 판정만 남는다({@code BrowserToolSites}). {@code browser_turn_wait} 는 탭을 다루지 않지만 같은 줄에 앞에 선
     * 건수를 적으려고 함께 둔다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」).
     */
    public static final List<McpToolName> BROWSER_TOOLS = List.of(McpToolName.BROWSER_PAGE_READ, McpToolName.BROWSER_PAGE_OPEN,
        McpToolName.BROWSER_PAGE_ACT, McpToolName.BROWSER_PAGE_SCREENSHOT, McpToolName.BROWSER_PAGE_CLICK, McpToolName.SERVICE_CONNECT,
        McpToolName.BROWSER_TURN_WAIT, McpToolName.BROWSER_LOGIN_NEEDED, McpToolName.BROWSER_SECRET_FILL, McpToolName.BROWSER_SIMPLE_AUTH_REQUEST, McpToolName.BROWSER_FILE_SAVE,
        McpToolName.BROWSER_FILE_UPLOAD);

    /** 지금은 없고 지난 실행 기록에만 남은 탭 도구다. */
    private static final List<String> OLD_BROWSER_TOOLS = List.of("browser_tabs", "browser_tab_close", "browser_tab_open");

    /**
     * 지난 대화를 찾고 읽는 도구다. 인자에 검색어와 기간이, 결과에 옛 대화의 발췌와 본문, 링크가 실린다(docs/features/chat/conversation-search/design.md 의
     * 「관리자가 볼 수 없는 것」). 정확한 이름과 {@code __} 뒤 이름만 가린다.
     */
    public static final List<McpToolName> CONVERSATION_TOOLS = List.of(McpToolName.CONVERSATION_SEARCH, McpToolName.CONVERSATION_READ);

    /** 예약 작업을 읽는 도구다. 인자에 작업 이름이, 결과에 지시문과 시작 글, 저장한 부탁이 실린다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> TASK_READ_TOOLS = List.of(McpToolName.TASK_LIST, McpToolName.TASK_READ);

    /** 비서 제안의 카드 초안을 검사하는 도구다. 인자에 기억과 메일에서 고른 제안의 글이 실린다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> SUGGESTION_TOOLS = List.of(McpToolName.TASK_SUGGESTION_CHECK);

    /** 내 파일을 본인 메일로 보내는 도구다. 결과에 파일 이름과 메일 주소가 실린다. 정확한 이름과 {@code __} 뒤 이름만 가린다. */
    public static final List<McpToolName> FILE_SEND_TOOLS = List.of(McpToolName.FILE_SPACE_SEND);


    /** 모델의 선택 브리프 원문이 시작 preview 와 오류에 실릴 수 있는 단일 위임 도구다. */
    public static boolean delegationBrief(String toolName) {
        return McpToolName.AGENT_DELEGATE.recordedAs(toolName);
    }


    /** 예약 작업을 읽는 도구인가. */
    public static boolean taskRead(String toolName) {
        return named(toolName, TASK_READ_TOOLS);
    }


    /** 지난 대화를 찾고 읽는 도구인가. */
    public static boolean conversation(String toolName) {
        return named(toolName, CONVERSATION_TOOLS);
    }


    /** 사이트 이름 대신 관리자용 판정이 남는 간편인증 도구다. */
    public static boolean simpleAuth(String toolName) {
        return McpToolName.BROWSER_SIMPLE_AUTH_REQUEST.recordedAs(toolName);
    }


    /** 할 일 본문 대신 서버가 정한 완료와 시작 상태만 남기는 도구다. */
    public static boolean followUpDone(String toolName) {
        return McpToolName.FOLLOW_UP_DONE.recordedAs(toolName);
    }


    /** 끝내기 도구의 성공 결과에 있는 상태만 기록하고 평가할 수 있다. */
    public static boolean followUpDoneStatus(String status) {
        return "done".equals(status) || "closed".equals(status) || "revised".equals(status) || "started".equals(status) || "confirm".equals(status) || "confirm_exists".equals(status);
    }


    /** 「내 브라우저」 탭 도구인가. */
    public static boolean browser(String toolName) {
        return named(toolName, BROWSER_TOOLS) || recorded(toolName, OLD_BROWSER_TOOLS);
    }


    /** 저장소 작업 지식의 결과에서 본문을 빼고 서버가 적은 제목만 남긴다. */
    public static boolean taskKnowledgeRead(String toolName) {
        return McpToolName.TASK_KNOWLEDGE_READ.recordedAs(toolName);
    }


    /** 사진·OCR 관찰 도구인가. */
    public static boolean mediaObservation(String toolName) {
        return named(toolName, MEDIA_OBSERVATION_TOOLS);
    }


    /** 원고 도구인가. */
    public static boolean contentDraft(String toolName) {
        return named(toolName, CONTENT_DRAFT_TOOLS);
    }


    /**
     * 사람에 관한 사실을 인자로 남기는 도구({@code memory_remember}, {@code memory_set_kinds}, {@code memory_forget}, 지식 문서 도구, 사용자 프로필 도구, 저장한 계좌 도구, 맡은 에이전트의 보고 {@code agent_report}, 질문 카드 {@code ask_user}, 결제 넘기기 도구, 비서 제안 초안 검사 도구, 내 파일을 메일로 보내는 도구)인가.
     * 시작과 끝 사건 모두 내용을 남기지 않는다. {@code memory_forget} 은 남길 본문이 인자에 들어 있고, 보고의 칸 값에는 이메일이나 전화번호가 들어올 수 있다
     * (docs/features/agent/multi-task-card/spec.md 의 DECISION44).
     */
    public static boolean remembers(String toolName) {
        return toolName != null
            && (toolName.endsWith(MEMORY_REMEMBER_TOOL_SUFFIX)
                || toolName.endsWith(MEMORY_FORGET_TOOL_SUFFIX)
                || named(toolName, MEMORY_KIND_TOOLS)
                || named(toolName, KNOWLEDGE_TOOLS)
                || named(toolName, USER_PROFILE_TOOLS)
                || named(toolName, ACCOUNT_TOOLS)
                || McpToolName.TASK_KNOWLEDGE_WRITE.recordedAs(toolName)
                || named(toolName, REPORT_TOOLS)
                || named(toolName, ASK_TOOLS)
                || named(toolName, PAYMENT_TOOLS)
                || named(toolName, SUGGESTION_TOOLS)
                || named(toolName, FILE_SEND_TOOLS));
    }


    /** 이 도구의 오류 글을 실행 기록에 남기지 않는가. 사건 스트림이 어느 사건에서든 내용을 버리는 도구 전부다. */
    public static boolean withholdsErrorText(String toolName) {
        if (toolName == null) {
            return false;
        }
        return mediaObservation(toolName)
            || contentDraft(toolName)
            || delegationBrief(toolName)
            || browser(toolName)
            || conversation(toolName)
            || taskRead(toolName)
            || taskKnowledgeRead(toolName)
            || toolName.endsWith(MEMORY_READ_TOOL_SUFFIX)
            || toolName.endsWith(MEMORY_SEARCH_TOOL_SUFFIX)
            || remembers(toolName)
            || toolName.contains(FOLLOW_UP_TOOL_MARK);
    }


    private static boolean named(String toolName, List<McpToolName> tools) {
        return tools.stream().anyMatch(tool -> tool.recordedAs(toolName));
    }


    /** 지난 실행 기록에만 남은 옛 이름의 목록이다. */
    private static boolean recorded(String toolName, List<String> names) {
        if (toolName == null) {
            return false;
        }
        for (String name : names) {
            if (toolName.equals(name) || toolName.endsWith("__" + name)) {
                return true;
            }
        }
        return false;
    }
}
