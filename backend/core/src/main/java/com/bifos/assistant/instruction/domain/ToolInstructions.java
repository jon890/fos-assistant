package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.contract.admin.InstructionKind;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * DB 로 옮긴 도구 설명의 선언이다. 본문이 한국어 설명이고 머리의 {@code lead} 가 설명 첫 문장이 되는 영어 요지다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolInstructions {

    private static final Map<McpToolName, InstructionDeclaration> DECLARATIONS = new EnumMap<>(Map.ofEntries(
        Map.entry(McpToolName.ACCOUNT_CARD, tool(2, "tool-account-card", "도구: 저장한 계좌 보기 또는 지우기",
            "action", "SHOW", "DELETE", "account_id", "account_list", "status", "card_opened")),
        Map.entry(McpToolName.ACCOUNT_LIST, tool("tool-account-list", "도구: 저장한 계좌 찾기")),
        Map.entry(McpToolName.BROWSER_SECRET_FILL, tool(2, "tool-browser-secret-fill", "도구: 저장한 로그인 값 넣기",
            "browser_page_read", "browser_login_needed", "fields", "username", "password", "submit_ref", "keep_ref", "money", "kind", "purchase_button", "effect",
            "login_result", "signed_in", "rejected")),
        Map.entry(McpToolName.ACCOUNT_SAVE, tool("tool-account-save", "도구: 계좌 저장 또는 수정",
            "asked", "true", "false", "number_tail", "owner", "SELF", "holder", "account_list", "account_id", "account_card", "status", "saved", "updated", "card_opened", "card_waiting", "isError")),
        Map.entry(McpToolName.BROWSER_FILE_SAVE, tool("tool-browser-file-save", "도구: 브라우저에서 받은 파일 저장",
            "EARLIER_FILE", "file", "NOT_THIS_CONVERSATION", "link", "file_space_read", "name", "file_space_send")),
        Map.entry(McpToolName.CONVERSATION_SEARCH, tool("tool-conversation-search", "도구: 지난 대화 찾기",
            "memory_search", "query", "from", "to", "items", "message", "day", "speaker", "user", "assistant", "excerpt", "attachments", "available", "link",
            "nextCursor", "cursor", "searchedFrom", "unreadable", "isError")),
        Map.entry(McpToolName.CONVERSATION_READ, tool("tool-conversation-read", "도구: 지난 대화 읽기",
            "conversation_search", "message", "cut", "isError")),
        Map.entry(McpToolName.FILE_SPACE_PUT, tool("tool-file-space-put", "도구: 내 파일에 넣기",
            "path", "/workspace/", "title", "description", "image_generate")),
        Map.entry(McpToolName.FILE_SPACE_SEARCH, tool("tool-file-space-search", "도구: 내 파일 찾기",
            "file_space_read", "query", "kind", "image", "document", "table", "from", "to", "title", "description", "savedOn", "conversation", "link", "more",
            "isError")),
        Map.entry(McpToolName.FILE_SPACE_READ, tool(2, "tool-file-space-read", "도구: 내 파일 읽기",
            "file_space_search", "link", "title", "format", "path", "offset", "returned", "total", "next_offset", "/workspace/", "isError")),
        Map.entry(McpToolName.FILE_SPACE_SEND, tool("tool-file-space-send", "도구: 내 파일을 내 메일로 보내기",
            "file_space_search", "link", "connector_id", "connections", "confirmed", "name", "address", "isError")),
        Map.entry(McpToolName.MEMORY_READ, tool(3, "tool-memory-read", "도구: 기억 읽기",
            "memory_search", "ids")),
        Map.entry(McpToolName.MEMORY_SEARCH, tool("tool-memory-search", "도구: 기억 찾기",
            "memory_read", "query", "kinds", "id", "nextCursor", "cursor")),
        Map.entry(McpToolName.MEMORY_REMEMBER, tool(3, "tool-memory-remember", "도구: 기억 남기기",
            "account_save", "knowledge_write", "task_knowledge_write", "user_profile_update", "memory_read", "memory_search", "memory_set_kinds", "content",
            "summary", "collection", "memory_id", "kinds", "replaces", "saved", "status", "similar_found", "profile_field", "kinds_updated",
            "already_saved", "unknown")),
        Map.entry(McpToolName.MEMORY_FORGET, tool(2, "tool-memory-forget", "도구: 기억 지우기",
            "memory_search", "memory_id", "user_said", "remaining_title", "remaining_content", "remaining_summary", "isError", "message")),
        Map.entry(McpToolName.MEMORY_UNDO, tool("tool-memory-undo", "도구: 기억 되돌리기",
            "memory_remember", "knowledge_write", "replaces", "memory_forget", "memory_id", "memory_search", "undoUntil", "isError")),
        Map.entry(McpToolName.MEMORY_SET_KINDS, tool(2, "tool-memory-set-kinds", "도구: 기억의 종류 바꾸기",
            "memory_search", "memory_id", "kinds", "saved", "unknown")),
        Map.entry(McpToolName.KNOWLEDGE_WRITE, tool(2, "tool-knowledge-write", "도구: 개인 지식 쓰기",
            "memory_remember", "memory_read", "memory_search", "memory_set_kinds", "user_profile_update", "document_key", "title", "content",
            "summary", "collection", "memory_id", "kinds", "replaces", "saved", "status", "similar_found", "profile_field", "kinds_updated",
            "already_saved", "unknown")),
        Map.entry(McpToolName.KNOWLEDGE_ARCHIVE, tool("tool-knowledge-archive", "도구: 개인 지식 보관하기",
            "memory_id", "/memory")),
        Map.entry(McpToolName.USER_PROFILE_READ, tool("tool-user-profile-read", "도구: 프로필 읽기")),
        Map.entry(McpToolName.USER_PROFILE_UPDATE, tool(2, "tool-user-profile-update", "도구: 프로필 바꾸기",
            "user_said", "tone.formality", "POLITE", "CASUAL", "tone.length", "SHORT", "DETAILED", "place.timezone", "anniversaries_set", "anniversaries_remove",
            "asked", "isError")),
        Map.entry(McpToolName.TASK_LIST, tool(2, "tool-task-list", "도구: 예약 작업 목록",
            "end_date", "ended", "task_update", "id", "title", "state", "ACTIVE", "PAUSED", "schedule", "next_run", "notify", "link", "daily_runs", "start_text", "watch", "created",
            "last_checked", "last_state", "site_blocked", "request", "text", "deleted", "daily_used", "daily_limit", "task_read", "/agents/", "isError", "next")),
        Map.entry(McpToolName.TASK_READ, tool("tool-task-read", "도구: 예약 작업 읽기",
            "task", "task_list", "instruction", "base_hash", "external-data", "isError", "next")),
        Map.entry(McpToolName.TASK_CREATE, withSlots("tool-task-create", "도구: 예약 작업 만들기", Set.of("service-time", "write-rules"),
            "watch", "title", "instruction", "request_quotes", "status", "daily_limit", "message", "cron", "fire_at", "next_run", "link", "isError", "next")),
        Map.entry(McpToolName.TASK_UPDATE, withSlots("tool-task-update", "도구: 예약 작업 고치기", Set.of("write-rules"),
            "instruction", "task_read", "external-data", "/tasks/", "watch", "request_quotes", "task_list", "request", "id", "drop_request_ids", "start_text",
            "notify", "isError", "next")),
        Map.entry(McpToolName.TASK_SET_STATE, tool(2, "tool-task-set-state", "도구: 예약 작업 멈추기와 켜기",
            "ended", "end_date", "task_update", "PAUSED", "paused", "active", "task_delete", "watch", "site_blocked", "isError", "next")),
        Map.entry(McpToolName.TASK_DELETE, tool("tool-task-delete", "도구: 예약 작업 지우기",
            "watch", "task_set_state", "isError", "next")),
        Map.entry(McpToolName.FOLLOW_UP_PROPOSE, tool(2, "tool-follow-up-propose", "도구: 할 일 남기기",
            "offer", "requested", "reason", "source", "start_text", "due_at", "/todo", "isError")),
        Map.entry(McpToolName.FOLLOW_UP_LIST, tool("tool-follow-up-list", "도구: 할 일 목록",
            "id", "title", "due_at", "waiting", "start_text", "follow_up_propose", "/todo")),
        Map.entry(McpToolName.FOLLOW_UP_DONE, tool(4, "tool-follow-up-done", "도구: 할 일 끝내기",
            "user_said", "follow_up_list", "start_text", "started", "status", "already_closed", "follow_up", "follow-up:", "key", "id", "id_required", "done",
            "confirm", "confirm_exists", "revised", "due_at", "none", "task_create", "work_tree_list", "column", "finished", "query", "title", "state", "/todo", "isError", "message")),
        Map.entry(McpToolName.BROWSER_FILE_UPLOAD, tool("tool-browser-file-upload", "도구: 사이트에 파일 올리기",
            "ref", "browser_page_read", "file", "files", "file_space_search", "link", "attachment:", "attachment_id", "file_space_put", "multiple", "isError")),
        Map.entry(McpToolName.CONNECTION_RESUME, tool("tool-connection-resume", "도구: 연결 준비 뒤 이어 가기",
            "resume", "connector_id", "status", "will_resume", "will_resume_after_check", "isError")),
        Map.entry(McpToolName.TASK_SUGGESTION_CHECK, tool(2, "tool-task-suggestion-check", "도구: 맡길 일 제안 초안 검사",
            "cards", "accepted", "problems", "field", "problem")),
        Map.entry(McpToolName.AGENT_LIST, tool("tool-agent-list", "도구: 맡길 에이전트 읽기",
            "code", "description", "connectors", "skills", "detached_connectors")),
        Map.entry(McpToolName.AGENT_DELEGATE, withParts(2, "tool-agent-delegate", "도구: 일 맡기기",
            Set.of("wait", "nowait", "rules", "wait.end", "nowait.end", "plan"), Set.of("waitSeconds", "tier-rules"),
            "agent_list", "agent_delegate_steps", "agent_ask_answer", "ask_user", "agent_code", "task", "purchase_scope", "note", "output", "wait", "title",
            "with_user_message")),
        Map.entry(McpToolName.AGENT_DELEGATE_STEPS, withParts(1, "tool-agent-delegate-steps", "도구: 일을 단계로 나눠 맡기기",
            Set.of("rules", "wait.end", "nowait.end", "plan", "plan.lead"), Set.of("waitSeconds", "tier-rules"),
            "agent_delegate", "agent_status", "agent_stop", "ask_user", "steps", "key", "name", "agent_code", "task", "after", "work_id", "subtask_id",
            "replaces", "STOPPED", "ALREADY_ENDED", "with_user_message", "title", "purchase_scope", "purchase_sites", "LOOKUP", "PREPARE", "BUY", "preview",
            "plan_only", "summary", "known", "questions", "label", "chips", "subtasks", "output", "note")),
        Map.entry(McpToolName.AGENT_STOP, withParts(2, "tool-agent-stop", "도구: 맡긴 일 멈추기", Set.of("rules", "plan"), Set.of(),
            "agent_delegate", "agent_delegate_steps", "agent_status", "subtask_id", "work_id", "execution_id", "result", "STOPPED", "ALREADY_ENDED",
            "APPROVED_RUNNING", "PAYMENT_SENT", "PAYMENT_DEFERRED", "RUNNING", "stop_requested")),
        Map.entry(McpToolName.AGENT_ASK_ANSWER, tool("tool-agent-ask-answer", "도구: 맡은 에이전트의 질문에 답 넘기기",
            "work_id", "ask_id", "answers")),
        Map.entry(McpToolName.AGENT_STATUS, withSlots(2, "tool-agent-status", "도구: 맡긴 일 상태 읽기", Set.of("statusWaitMax"),
            "work_id", "subtask_id", "execution_id", "wait_seconds", "TIMED_OUT", "ask", "note", "work_tree_read",
            "waiting_cards", "holds_browser", "browser_holder")),
        Map.entry(McpToolName.AGENT_REPORT, tool(2, "tool-agent-report", "도구: 맡은 일 결과 보고",
            "ask_user", "agent_delegate", "summary", "achieved", "verified", "evidence", "site_blocked", "site_refused", "web_extract", "connection_not_needed", "fields", "name",
            "before", "after", "state", "applied", "waiting", "not_yet", "wait_label", "sensitive", "kind", "profile", "resume", "shopping", "ledger",
            "schedule", "research", "next_action", "label", "url", "view", "site", "steps", "stage", "find", "pick", "options", "seller", "checkout",
            "review", "approve", "result")),
        Map.entry(McpToolName.ASK_USER, withSlots(2, "tool-ask-user", "도구: 맡은 일 중에 사용자에게 묻기",
            Set.of("questionsRange", "optionsRange", "titleRange", "contentRange"), "questions", "text", "why", "header", "options", "label", "description",
            "emoji", "recommended", "multiple", "reason", "save", "title", "content", "collection", "orderCheckId")),
        Map.entry(McpToolName.CONNECTOR_LIST, tool("tool-connector-list", "도구: 외부 서비스 연결 목록",
            "service_connect", "connector_id", "id", "title", "connected", "thisAgent", "reason", "readyInMinutes", "link", "ready", "pending", "stopped",
            "none", "/connections")),
        Map.entry(McpToolName.WORK_TREE_LIST, tool("tool-work-tree-list", "도구: 작업 보드 찾기",
            "column", "waiting", "running", "finished", "query", "from", "to", "key", "kind", "title", "line", "state", "day", "more", "work_tree_read",
            "follow_up_list", "isError")),
        Map.entry(McpToolName.WORK_TREE_READ, tool("tool-work-tree-read", "도구: 작업 하나 읽기",
            "work_tree_list", "key", "day", "link", "answer:", "file:", "work_id", "subtask_id", "execution_id", "agent_status", "isError")),
        Map.entry(McpToolName.CONTENT_DRAFT_IMAGE, tool("tool-content-draft-image", "도구: 원고 사진 꺼내기",
            "title", "assetId", "fileName", "photoDir", "photo_dir", "IMAGE_SOURCE_GONE")),
        Map.entry(McpToolName.CONTENT_DRAFT_PREVIEW, tool("tool-content-draft-preview", "도구: 원고 미리 만들기",
            "preview", "revision", "assetIds", "omittedAssetIds", "bindingId")),
        Map.entry(McpToolName.CONTENT_DRAFT_READ, tool("tool-content-draft-read", "도구: 원고 읽기",
            "revision")),
        Map.entry(McpToolName.CONTENT_DRAFT_SAVE, tool("tool-content-draft-save", "도구: 원고 임시저장",
            "content_draft_preview", "snapshot", "snapshotId", "status", "SUCCEEDED", "PREVIEW_READY")),
        Map.entry(McpToolName.CONTENT_DRAFT_WRITE, tool("tool-content-draft-write", "도구: 원고 쓰기",
            "requestId", "draftId", "expectedRevision", "assetId", "CONTENT_DRAFT_DUPLICATE_PHOTO")),
        Map.entry(McpToolName.ARTIFACT_WRITE, tool("tool-artifact-write", "도구: 결과물 파일 쓰기",
            "conversation_id", "path", "content", "source_url", "title", "description")),
        Map.entry(McpToolName.LIST_MEDIA_OBSERVATIONS, tool("tool-list-media-observations", "도구: 사진 관찰 읽기",
            "coverage", "attachment_inspect")),
        Map.entry(McpToolName.RECORD_MEDIA_OBSERVATION, tool("tool-record-media-observation", "도구: 사진 관찰 남기기",
            "coverage", "UNKNOWN", "MODEL_UNVERIFIED", "currentRevision")),
        Map.entry(McpToolName.TASK_KNOWLEDGE_READ, tool("tool-task-knowledge-read", "도구: 작업 지식 읽기",
            "site", "topic", "section", "browser", "body", "overlay", "pending")),
        Map.entry(McpToolName.TASK_KNOWLEDGE_RESULT, tool("tool-task-knowledge-result", "도구: 작업 지식을 따른 결과 남기기",
            "ref", "followed", "failed", "overlay", "pending", "proposal", "reason")),
        Map.entry(McpToolName.TASK_KNOWLEDGE_WRITE, tool(2, "tool-task-knowledge-write", "도구: 작업 지식 남기기",
            "task_knowledge_read", "site", "section", "proposal", "includes_unverified", "overlay", "revision", "expected_revision", "USUAL_OPTION", "DO_NOT", "ADD", "REPLACE", "kind", "mode", "about", "text", "browser", "topic", "title", "content", "item_id"))));

    static {
        DECLARATIONS.replaceAll((tool, declaration) -> declaration.usedIn(InstructionKind.TOOL, "이 도구를 받은 실행"));
    }


    /** 그 도구의 설명 선언이다. 등록부 밖에서 정의하는 도구라면 빈 값이다. */
    public static Optional<InstructionDeclaration> of(McpToolName tool) {
        return Optional.ofNullable(DECLARATIONS.get(tool));
    }


    static Collection<InstructionDeclaration> all() {
        return DECLARATIONS.values();
    }


    private static InstructionDeclaration tool(String key, String title, String... names) {
        return tool(1, key, title, names);
    }


    /** 코드가 값을 채우는 자리가 있는 설명이다. 값은 도구 클래스의 {@code variant()} 가 준다. */
    private static InstructionDeclaration withSlots(String key, String title, Set<String> slots, String... names) {
        return withSlots(1, key, title, slots, names);
    }


    private static InstructionDeclaration withSlots(int contract, String key, String title, Set<String> slots, String... names) {
        return new InstructionDeclaration(new InstructionId(key, contract), title, Set.of(), slots, Set.of(names));
    }


    /** 지금 설정에 따라 문장을 골라 잇는 설명이다. 이을 문장은 도구 클래스의 {@code variant()} 가 고른다. */
    private static InstructionDeclaration withParts(
        int contract, String key, String title, Set<String> parts, Set<String> slots, String... names) {
        return new InstructionDeclaration(new InstructionId(key, contract), title, parts, slots, Set.of(names));
    }


    private static InstructionDeclaration tool(int contract, String key, String title, String... names) {
        return new InstructionDeclaration(new InstructionId(key, contract), title, Set.of(), Set.of(), Set.of(names));
    }
}
