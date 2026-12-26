package com.bifos.assistant.context.application.dto;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
    TASK_KNOWLEDGE,
    SERVICE_CONCEPTS,
    SEARCH,
    VERIFY,
    REPORTED_PROBLEM,
    CONNECTED_FACTS,
    MEMORY,
    PERSONAL_KNOWLEDGE,
    CALENDAR,
    LINKED_RECORDS,
    NEXT_STEP_HABIT,
    WORK_WRAPUP;


    /**
     * 경로 변수의 열쇠를 읽는다. enum 으로 바로 받으면 Spring 이 400 을 내므로 문자열로 받아 여기서 바꾼다.
     *
     * @throws ApiException 모르는 열쇠면 {@code SHARED_INSTRUCTION_UNKNOWN}
     */
    public static InstructionSectionKey parse(String value) {
        for (InstructionSectionKey key : values()) {
            if (key.name().equals(value)) {
                return key;
            }
        }
        throw new ApiException(ErrorCode.SHARED_INSTRUCTION_UNKNOWN, "unknown shared instruction section");
    }


    /** 이 절의 {@code group_setting} 설정 종류다. */
    public String settingKey() {
        return GroupSetting.INSTRUCTION_PREFIX + name();
    }
}
