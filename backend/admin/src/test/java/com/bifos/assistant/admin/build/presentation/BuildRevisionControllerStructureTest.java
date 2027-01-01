package com.bifos.assistant.admin.build.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BuildRevisionControllerStructureTest {

    @Test
    @DisplayName("빌드 커밋 조회 응답 타입을 컨트롤러 안에 두지 않는다")
    void responseRecordIsOutsideController() {
        assertThat(BuildRevisionController.class.getDeclaredClasses()).noneMatch(Class::isRecord);
    }
}
