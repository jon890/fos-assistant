package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.taskcatalog.application.dto.BasisState;
import com.bifos.assistant.taskcatalog.domain.type.CatalogReason;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 저장된 까닭 코드에서 추천 카드의 상태를 만드는 규칙을 고정한다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」). */
class CatalogBasisStateTest {

    @ParameterizedTest(name = "{0} {1} -> {2}, {3}")
    @DisplayName("숨김, 시작, 빼기는 까닭 코드로 가르고, 모르는 코드로 닫은 근거는 숨긴 것으로, 되돌린 근거는 본 것으로 읽는다")
    @CsvSource({
        "DISMISSED, TASK_CATALOG_HIDE, HIDDEN, HIDDEN",
        "DISMISSED, TASK_CATALOG_START, STARTED, STARTED",
        "DISMISSED, TASK_CATALOG_EXCLUDE, EXCLUDED, EXCLUDED",
        "DISMISSED, SOMETHING_OLD, HIDDEN, HIDDEN",
        "DISMISSED, , HIDDEN, HIDDEN",
        "RESTORED, TASK_CATALOG_RESTORE, OPEN, SEEN"})
    void readsStoredReason(FeedbackEventType type, String code, BasisState state, String past) {
        ReactionRecord control = new ReactionRecord(1L, 2L, "task_catalog_basis:a", null, type, code, "TASK_CATALOG", null, Instant.EPOCH, null);

        assertThat(CatalogBasisLedger.state(control)).isEqualTo(state);
        assertThat(CatalogBasisLedger.pastState(control, false).name()).isEqualTo(past);
    }


    @Test
    @DisplayName("제어가 없는 근거는 열려 있고, 화면에서 봤는지에 따라 SEEN 이나 UNSEEN 이다")
    void withoutControl() {
        assertThat(CatalogBasisLedger.state(null)).isEqualTo(BasisState.OPEN);
        assertThat(CatalogBasisLedger.pastState(null, true).name()).isEqualTo("SEEN");
        assertThat(CatalogBasisLedger.pastState(null, false).name()).isEqualTo("UNSEEN");
    }


    @Test
    @DisplayName("저장하는 까닭 코드는 글자 상수로 적던 때와 같다")
    void keepsStoredCodes() {
        assertThat(CatalogReason.values()).extracting(CatalogReason::code).containsExactly("TASK_CATALOG_HIDE", "TASK_CATALOG_START",
            "TASK_CATALOG_EXCLUDE", "TASK_CATALOG_RESUME", "TASK_CATALOG_RELEASE", "TASK_CATALOG_RESTORE");
    }
}
