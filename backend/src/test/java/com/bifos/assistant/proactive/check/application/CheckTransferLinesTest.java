package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 옮긴 줄의 첫 줄에 붙는 목적격 조사를 본다(사건 감지 계기의 「「메일 담당」 이 새 메일을 살펴봤어요」). */
class CheckTransferLinesTest {

    @Test
    @DisplayName("받침이 있는 명사는 「을」, 없는 명사는 「를」, 한글이 아니면 「을(를)」, 비었으면 「소식을」 이다")
    void attachesObjectParticle() {
        assertThat(CheckTransferLines.withObject("메일")).isEqualTo("메일을");
        assertThat(CheckTransferLines.withObject("일정")).isEqualTo("일정을");
        assertThat(CheckTransferLines.withObject("뉴스")).isEqualTo("뉴스를");
        assertThat(CheckTransferLines.withObject("RSS")).isEqualTo("RSS을(를)");
        assertThat(CheckTransferLines.withObject(" ")).isEqualTo("소식을");
        assertThat(CheckTransferLines.withObject(null)).isEqualTo("소식을");
    }
}
