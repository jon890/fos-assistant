package com.bifos.assistant.shared.domain.type;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 비서가 이 서버에 부르는 MCP 도구의 이름이다. 밖으로 나가는 글자는 여기에만 둔다(ADR-20261225 / mcp-tool-registry).
 *
 * <p>글자는 Hermes 쪽 Python 과 저장한 실행 기록이 함께 쓴다. 상수 이름은 바꿔도 되지만 글자는 바꾸지 않는다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum McpToolName {
    // 기억과 지식
    MEMORY_READ("memory_read"),
    MEMORY_SEARCH("memory_search"),
    MEMORY_REMEMBER("memory_remember"),
    MEMORY_SET_KINDS("memory_set_kinds"),
    MEMORY_FORGET("memory_forget"),
    MEMORY_UNDO("memory_undo"),
    USER_PROFILE_READ("user_profile_read"),
    USER_PROFILE_UPDATE("user_profile_update"),
    ACCOUNT_LIST("account_list"),
    ACCOUNT_SAVE("account_save"),
    ACCOUNT_CARD("account_card"),
    KNOWLEDGE_WRITE("knowledge_write"),
    KNOWLEDGE_ARCHIVE("knowledge_archive"),
    TASK_KNOWLEDGE_READ("task_knowledge_read"),
    TASK_KNOWLEDGE_WRITE("task_knowledge_write"),
    TASK_KNOWLEDGE_RESULT("task_knowledge_result"),
    // 에이전트에게 맡기는 일
    AGENT_LIST("agent_list"),
    AGENT_DELEGATE("agent_delegate"),
    AGENT_DELEGATE_STEPS("agent_delegate_steps"),
    AGENT_STATUS("agent_status"),
    AGENT_STOP("agent_stop"),
    AGENT_REPORT("agent_report"),
    AGENT_ASK_ANSWER("agent_ask_answer"),
    ASK_USER("ask_user"),
    APPROVAL_RESUME("approval_resume"),
    // 대화와 원고, 파일
    CONVERSATION_SEARCH("conversation_search"),
    CONVERSATION_READ("conversation_read"),
    ARTIFACT_WRITE("artifact_write"),
    FILE_SPACE_PUT("file_space_put"),
    FILE_SPACE_SEARCH("file_space_search"),
    FILE_SPACE_READ("file_space_read"),
    FILE_SPACE_SEND("file_space_send"),
    LIST_MEDIA_OBSERVATIONS("list_media_observations"),
    RECORD_MEDIA_OBSERVATION("record_media_observation"),
    CONTENT_DRAFT_WRITE("content_draft_write"),
    CONTENT_DRAFT_READ("content_draft_read"),
    CONTENT_DRAFT_IMAGE("content_draft_image"),
    CONTENT_DRAFT_PREVIEW("content_draft_preview"),
    CONTENT_DRAFT_SAVE("content_draft_save"),
    // 할 일과 예약 작업, 연결
    FOLLOW_UP_PROPOSE("follow_up_propose"),
    FOLLOW_UP_LIST("follow_up_list"),
    FOLLOW_UP_DONE("follow_up_done"),
    WORK_TREE_LIST("work_tree_list"),
    WORK_TREE_READ("work_tree_read"),
    TASK_LIST("task_list"),
    TASK_READ("task_read"),
    TASK_CREATE("task_create"),
    TASK_UPDATE("task_update"),
    TASK_SET_STATE("task_set_state"),
    TASK_DELETE("task_delete"),
    TASK_SUGGESTION_CHECK("task_suggestion_check"),
    CONNECTOR_LIST("connector_list"),
    CONNECTION_RESUME("connection_resume"),
    SERVICE_CONNECT("service_connect"),
    // 브라우저와 구매
    BROWSER_PAGE_OPEN("browser_page_open"),
    BROWSER_PAGE_READ("browser_page_read"),
    BROWSER_PAGE_SCREENSHOT("browser_page_screenshot"),
    BROWSER_PAGE_CLICK("browser_page_click"),
    BROWSER_PAGE_ACT("browser_page_act"),
    BROWSER_TURN_WAIT("browser_turn_wait"),
    BROWSER_LOGIN_NEEDED("browser_login_needed"),
    BROWSER_SECRET_FILL("browser_secret_fill"),
    BROWSER_SIMPLE_AUTH_REQUEST("browser_simple_auth_request"),
    BROWSER_FILE_SAVE("browser_file_save"),
    BROWSER_FILE_UPLOAD("browser_file_upload"),
    BROWSER_HANDOFF("browser_handoff"),
    /** {@link #BROWSER_HANDOFF} 로 합친 옛 이름이다. 지난 대화를 이어 부르면 새 이름을 쓰라고 거절한다. */
    PAYMENT_HANDOFF("payment_handoff"),
    PAYMENT_ORDERS_REPORT("payment_orders_report"),
    PURCHASE_CANDIDATES("purchase_candidates"),
    PURCHASE_PREVIEW_REPORT("purchase_preview_report"),
    // 비서에게 목록으로 주지 않고 Hermes 의 hook 이 이 이름으로 서명해 부르는 도구
    PRODUCT_PAGE_READ("product_page_read"),
    ATTACHMENT_INSPECT("attachment_inspect"),
    IMAGE_GENERATE("image_generate"),
    FOUND_LINKS("found_links");


    /** Hermes 가 실행 사건에 적는 이름의 앞머리다. 이 서버의 도구에만 붙는다. */
    public static final String RUN_PREFIX = "mcp__fos_assistant__";
    private static final Map<String, McpToolName> BY_WIRE = Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(McpToolName::wire, Function.identity()));

    /** 비서가 받고 부르는 글자다. */
    private final String wire;


    /** 이 서버에 없는 이름이면 빈 값이다. */
    public static Optional<McpToolName> find(String wire) {
        return Optional.ofNullable(BY_WIRE.get(wire));
    }


    /** 로그에도 부르는 글자 그대로 남긴다. */
    @Override
    public String toString() {
        return wire;
    }


    /** 실행 사건에 적히는 이름이다. 예: {@code mcp__fos_assistant__memory_read} */
    public String runName() {
        return RUN_PREFIX + wire;
    }


    /** 실행 기록의 이름이 이 도구인가. 맨 이름과 서버 이름이 앞에 붙은 이름을 함께 받는다. */
    public boolean recordedAs(String toolName) {
        return toolName != null && (toolName.equals(wire) || toolName.endsWith("__" + wire));
    }
}
