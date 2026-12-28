package com.bifos.assistant.mcp.tool.task.application.port;

import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolFailure;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolResult;
import com.bifos.assistant.shared.auth.CurrentUser;

/**
 * 에이전트가 요청자의 예약 작업을 읽고 만들고 고치고 멈추고 지우는 길이다(스펙 service-concepts REQ7-REQ10). 구현은
 * {@code task} 가 갖고 mcp 는 task 를 import 하지 않는다.
 *
 * <p>계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR2 예약 작업 도구」 가 갖는다. 요청자 자신의 일반 예약 작업만
 * 다룬다. 실패는 예외가 아니라 {@link TaskToolFailure} 다.
 *
 * @see TaskToolResult
 */
public interface TaskRequests {

    TaskToolResult list(CurrentUser user);


    /**
     * 요청자의 작업 하나를 지시문과 함께 읽는다. 남의 작업은 없는 작업과 같은 답이다.
     *
     * @param task 작업 번호나 이름
     */
    TaskToolResult read(CurrentUser user, String task);


    /**
     * @param originExecutionId 호출자가 검증한 현재 실행 번호. 작업의 에이전트와 대화를 정한다
     * @param instructedByPerson 사용자가 직접 쓴 글로만 시작한 루트 실행이 불렀는가. 거짓이면 사용자가 정한 지시로 적지 않는다
     */
    TaskToolResult create(CurrentUser user, Long originExecutionId, TaskToolInput input, boolean instructedByPerson);


    /**
     * @param originExecutionId 호출자가 검증한 현재 실행 번호. 지켜보기의 처음 부탁을 그 대화에서 찾는다
     * @param task 작업 번호나 이름
     * @param unattended 사용자가 없는 실행이 불렀는가. 그 실행은 지켜보기를 고치지 못한다
     * @param instructedByPerson 사용자가 직접 쓴 글로만 시작한 루트 실행이 불렀는가. 거짓이면 바꾼 지시를 사용자가 정한 것으로 적지 않는다
     */
    TaskToolResult update(
        CurrentUser user, Long originExecutionId, String task, TaskToolInput changes, boolean unattended, boolean instructedByPerson);


    /**
     * @param paused 참이면 멈추고 거짓이면 다시 켠다
     * @param unattended 사람이 시작하지 않은 일에서 나왔고 사용자의 글도 받지 않은 실행이 불렀는가. 그 실행은 멈춘 작업을 켜지 못한다
     */
    TaskToolResult setPaused(CurrentUser user, String task, boolean paused, boolean unattended);


    /** 승인 카드 없이 바로 지운다. */
    TaskToolResult delete(CurrentUser user, String task);
}
