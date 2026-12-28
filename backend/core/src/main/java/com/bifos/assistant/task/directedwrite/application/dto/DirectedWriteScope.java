package com.bifos.assistant.task.directedwrite.application.dto;

import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.shared.util.HiddenCharacters;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;

/**
 * 예약 작업의 지시가 쓰기를 열 수 있는지의 판정이다. 시킨 쓰기 읽기, 호출 판정, 도구 결과의 {@code outside_access}, 화면의 확인이 함께 쓴다
 * (docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」).
 *
 * @param openable 사용자가 지시를 정하면 쓰기를 열 수 있는 작업인가. 지켜보기, 연결이 만든 작업, 다른 에이전트에게 맡기는 지시는 언제나 읽기만 한다. 보이지 않는 문자가 든
 * 지시는 사용자가 그 글을 다 보지 못했으므로 열지 않는다
 * @param directed 열 수 있는 작업이고 지금 지시를 사용자가 화면에서 정했거나, 대화에서 적은 지시에 근거가 되는 사용자의 글이 있는가
 * @param awaitsConfirmation 비서가 적은 지시라 사용자의 글이 시킨 쓰기만 열리고, 사용자가 화면에서 확인하면 지시대로 열리는가
 */
public record DirectedWriteScope(boolean openable, boolean directed, boolean awaitsConfirmation) {

    /** 확인하기 전에도 사용자가 직접 쓴 글이 근거라 열려 있는가. 화면은 이때 경고하지 않고 약하게 안내한다. */
    public boolean directedByRequest() {
        return directed && awaitsConfirmation;
    }


    public static DirectedWriteScope of(Task task) {
        boolean openable = task.kind() == TaskKind.TURN && task.connectorOrigin() == null
            && DelegatedSkillCommand.parse(task.instruction()).isEmpty() && !HiddenCharacters.in(task.instruction());
        return new DirectedWriteScope(openable, openable && task.userInstructedAt() != null, openable && task.instructionConfirmable());
    }
}
