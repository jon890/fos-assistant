package com.bifos.assistant.instruction.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionChange;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionId;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 저장소의 사본과 변경 파일이 지금 코드의 선언과 짝인지 CI 에서 본다. */
class InstructionCopiesTest {

    private final Map<InstructionId, InstructionDocument> copies = new InstructionCopies().read();
    private final Map<InstructionId, InstructionChange> changes = new InstructionChanges().read();
    private final Map<String, Integer> declared = InstructionCatalog.current().declarations().stream()
        .map(InstructionDeclaration::id)
        .collect(Collectors.toMap(InstructionId::key, InstructionId::contract));


    @Test
    @DisplayName("사본과 변경 파일로 만든 한 벌이 모든 선언을 만족한다")
    void copiesAndChangesSatisfyEveryDeclaration() {
        assertThat(InstructionTestSupport.fromRepository().sourceRef()).isEqualTo("instructions@r1");
    }


    @Test
    @DisplayName("쓰지 않는 사본이 없고, 변경 파일은 사본보다 새 모양 번호이면서 선언의 번호를 넘지 않는다")
    void hasNoLeftoverFiles() {
        Map<String, Integer> copied = copies.keySet().stream().collect(Collectors.toMap(InstructionId::key, InstructionId::contract));

        assertThat(declared.keySet()).containsAll(copied.keySet());
        assertThat(changes.keySet()).allSatisfy(id -> assertThat(id.contract())
            .as("변경 파일 %s 는 사본이 따라잡았으면 지우고, 선언의 모양 번호를 함께 올린다", id)
            .isGreaterThan(copied.getOrDefault(id.key(), 0))
            .isLessThanOrEqualTo(declared.getOrDefault(id.key(), 0)));
    }


    @Test
    @DisplayName("새 지시문의 변경 파일이 머리에 적은 보호 문장은 모두 본문에 글자 그대로 있다")
    void guardsOfNewInstructionsStandInTheBody() {
        assertThat(changes.values()).filteredOn(InstructionChange::creates).isNotEmpty().allSatisfy(change -> assertThat(change.document().guards())
            .as("변경 파일 %s 의 보호 문장", change.id())
            .allSatisfy(guard -> assertThat(change.document().body()).contains(guard.text())));
    }
}
