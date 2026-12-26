package com.bifos.assistant.mcp.domain;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 기억을 저장하는 도구의 결과가 갖는 저장 여부와 상태다. 표는 {@code docs/features/memory/career-doc-types/design.md} 의 「저장 결과」 가 갖는다. 비서는 {@code saved=true}
 * 를 받은 문서만 저장했다고 말한다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum MemorySaveStatus {
    CREATED(true, "created"),
    UPDATED(true, "updated"),
    /** 종류만 바뀌었거나 이미 그 종류다. 내용을 저장했다는 뜻이 아니다. */
    KINDS_UPDATED(true, "kinds_updated"),
    ALREADY_SAVED(true, "already_saved"),
    SIMILAR_FOUND(false, "similar_found"),
    PROFILE_FIELD(false, "profile_field"),
    SECRET_REFUSED(false, "secret_refused"),
    ARCHIVED_COPY(false, "archived_copy"),
    SUPERSEDED_COPY(false, "superseded_copy"),
    WRONG_TOOL(false, "wrong_tool"),
    TARGET_NOT_FOUND(false, "target_not_found"),
    NOT_ALLOWED(false, "not_allowed"),
    /** 종류를 붙일 수 없는 그룹 기억이다. */
    KIND_NOT_ALLOWED(false, "kind_not_allowed"),
    INVALID_ARGUMENTS(false, "invalid_arguments"),
    KEY_EXISTS(false, "key_exists"),
    KEY_FORGOTTEN(false, "key_forgotten"),
    NO_SOURCE(false, "no_source"),
    /** 하루 정리가 예매와 딸린 기록의 묶음을 쓰거나 고치거나 합치려 했다. 묶음은 읽고 보관만 한다. */
    LINKED_RECORD(false, "linked_record"),
    HELD(false, "held"),
    LIMIT(false, "limit"),
    UNAVAILABLE(false, "unavailable"),
    /** 서버 오류로 저장됐는지 확인하지 못했다. */
    UNCONFIRMED("unknown", "unconfirmed");


    /** {@code true}, {@code false} 나 글 {@code "unknown"} 이다. */
    private final Object saved;
    private final String status;


    /**
     * 글로 된 결과의 첫 줄이다. 고정 낱말, 번호, 종류 key 만 적는다. 사용자의 글이 {@code saved=true} 를 흉내 내지 못한다.
     *
     * @param memoryId 저장했거나 이미 있거나 고칠 줄의 번호. 알릴 번호가 없으면 null 이다
     * @param kinds 저장한 뒤 그 줄의 종류 key. 없으면 빈 목록이다
     * @param notReplaced 합치기에서 대신하지 못한 번호. 없으면 빈 목록이다
     */
    public String line(Long memoryId, List<String> kinds, List<Long> notReplaced) {
        return "saved=" + saved + " status=" + status + (memoryId == null ? "" : " memory_id=" + memoryId)
            + (kinds.isEmpty() ? "" : " kinds=" + String.join(",", kinds))
            + (notReplaced.isEmpty() ? "" : " not_replaced=" + notReplaced.stream().map(String::valueOf).collect(Collectors.joining(",")));
    }


    /** 알릴 번호가 없는 결과의 첫 줄이다. */
    public String line() {
        return line(null, List.of(), List.of());
    }


    /** JSON 으로 된 결과에 넣는 두 칸이다. */
    public Map<String, Object> fields() {
        return Map.of("saved", saved, "status", status);
    }
}
