package com.bifos.assistant.context.application.dto;

import com.bifos.assistant.user.domain.GroupSetting;

/**
 * 공통 지침 절의 열쇠다. 선언 순서가 실행 지침에 이어 붙이는 순서이고 바꾸지 않는다(스펙 {@code docs/features/admin/shared-instructions/spec.md} 의
 * DECISION11). 절마다의 제목, 넣는 실행, 기본값은 {@code context.application} 의 절 목록이 갖는다.
 *
 * <p>이름은 {@code group_setting} 의 설정 종류에 들어가므로 바꾸거나 지우면 남은 줄을 옮기는 마이그레이션을 함께 낸다
 * ({@code backend/docs/data-schema.md} 의 {@code group_setting}).
 */
public enum InstructionSectionKey {
    ANSWER_FORMAT,
    RESULT_BLOCK,
    TOOL_CALL,
    TOOL_FAILURE,
    APPROVAL_CARD,
    RELOGIN,
    CONNECTION_CARD,
    SERVICE_CONCEPTS,
    SEARCH,
    VERIFY,
    MEMORY;


    /** 이 절의 {@code group_setting} 설정 종류다. */
    public String settingKey() {
        return GroupSetting.INSTRUCTION_PREFIX + name();
    }
}
