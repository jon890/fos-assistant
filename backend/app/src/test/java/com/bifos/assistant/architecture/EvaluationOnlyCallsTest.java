package com.bifos.assistant.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 평가 실행기만 부를 준비 메서드를 다른 곳에서 부르지 않는지 본다(docs/features/admin/eval-screen-actions/design.md 의 「실행하지 못한 승인 준비(DECISION2)」).
 * 화면 단추가 없는 길이라 컨트롤러나 다른 서비스가 부르면 사람이 누르지 않은 승인 닫기가 생긴다.
 */
@Tag("architecture")
class EvaluationOnlyCallsTest {

    @Test
    @DisplayName("기다리는 승인을 실행하지 못함으로 닫는 준비 메서드는 평가의 화면 동작 패키지만 부른다")
    void onlyScreenActionsCloseUnexecutedApprovals() {
        noClasses().that()
            .resideOutsideOfPackages("com.bifos.assistant.quality.screenaction..", "com.bifos.assistant.connector.approval.application..")
            .should()
            .callMethod(ConnectorActionService.class, "closeUnexecutedForEvaluation", CurrentUser.class, UUID.class)
            .because("평가 실행기만 준비 동작으로 승인 줄을 닫는다")
            .check(ArchitectureRulesTest.MAIN);
    }


    @Test
    @DisplayName("되돌리기 기록 없이 개인 요령을 만드는 준비 메서드는 평가의 화면 동작 패키지만 부른다")
    void onlyScreenActionsPrepareTaskKnowledge() {
        noClasses().that()
            .resideOutsideOfPackages("com.bifos.assistant.quality.screenaction..", "com.bifos.assistant.memory.taskknowledge.application..")
            .should()
            .callMethod(TaskKnowledge.class, "prepareForEvaluation", CurrentUser.class, String.class, String.class, String.class)
            .because("평가 문항 준비만 사용자의 되돌리기 목록에 남지 않는 개인 요령을 만든다")
            .check(ArchitectureRulesTest.MAIN);
    }
}
