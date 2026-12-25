package com.bifos.assistant.worktree.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.worktree.domain.type.WorkTreeColumn;
import com.bifos.assistant.worktree.domain.type.WorkTreeKind;
import com.bifos.assistant.worktree.domain.type.WorkTreeWait;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서에게 주는 작업 한 줄의 글을 고정한다(docs/features/agent/work-tree/design.md 의 「지금 단계」 예시). */
class WorkTreeLineTest {

    @Test
    @DisplayName("할 일은 종류와 기한, 맡긴 일은 기다리는 것과 그 이름, 큰 작업은 끝난 수와 진행 한 줄을 적고 끝에 key 를 둔다")
    void rendersDesignExamples() {
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.FOLLOW_UP, false, "병원 예약하기", WorkTreeWait.FOLLOW_UP, null, null, null,
            LocalDateTime.of(2026, 12, 9, 0, 0), null, "follow-up:3f2a").text())
                .isEqualTo("- [대기] 병원 예약하기(할 일, 기한 12월 9일) key=follow-up:3f2a");
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.TASK, false, "두유 주문", WorkTreeWait.APPROVAL, "결제하기", null, null, null,
            null, "task:812").text())
                .isEqualTo("- [대기] 두유 주문(맡긴 일): 승인을 기다린다. 결제하기 key=task:812");
        assertThat(line(WorkTreeColumn.RUNNING, WorkTreeKind.TASK, true, "이사 준비", null, null, 2, 5, null, "쿠팡 상품 검색", "work:77")
            .text())
                .isEqualTo("- [진행 중] 이사 준비(큰 작업, 5개 중 2개 끝남): 쿠팡 상품 검색 key=work:77");
    }


    @Test
    @DisplayName("진행 한 줄이 없으면 「하는 중」, 실행 중 승인은 「실행하는 중」, 시각이 있는 기한은 시각까지 적는다")
    void rendersFallbacks() {
        assertThat(line(WorkTreeColumn.RUNNING, WorkTreeKind.TASK, false, null, null, null, null, null, null, null, "task:1").text())
            .isEqualTo("- [진행 중] 맡긴 일(맡긴 일): 하는 중 key=task:1");
        assertThat(line(WorkTreeColumn.RUNNING, WorkTreeKind.APPROVAL, false, "메일 보내기", null, null, null, null, null, null,
            "approval:9").text())
                .isEqualTo("- [진행 중] 메일 보내기(승인한 일): 실행하는 중 key=approval:9");
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.FOLLOW_UP, false, "약 먹기", WorkTreeWait.FOLLOW_UP, null, null, null,
            LocalDateTime.of(2026, 12, 9, 18, 30), null, "follow-up:1").text())
                .isEqualTo("- [대기] 약 먹기(할 일, 기한 12월 9일 18:30) key=follow-up:1");
    }


    @Test
    @DisplayName("맡긴 일의 질문은 질문 글을 넣지 않고 「질문에 답을 기다린다」 만 적는다. 질문 글은 질문 구역이 준다")
    void omitsQuestionText() {
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.TASK, false, "여행 계획", WorkTreeWait.ASK, "바다로 갈까요?", null, null, null,
            null, "task:3").text())
                .isEqualTo("- [대기] 여행 계획(맡긴 일): 질문에 답을 기다린다 key=task:3")
                .doesNotContain("바다");
    }


    @Test
    @DisplayName("로그인과 연결 넘기기는 종류 이름과 기다리는 것이 다르고, 실행하지 못한 승인은 다시 시도할 수 있는지 적는다")
    void rendersHandoffsAndRefusals() {
        WorkTreeLine login = new WorkTreeLine(WorkTreeColumn.WAITING, WorkTreeKind.HANDOFF, false, "네이버 쇼핑", WorkTreeWait.HANDOFF, HandoffNeed.LOGIN,
            "네이버 쇼핑", null, false, null, null, null, null, "handoff:1");
        assertThat(login.text()).isEqualTo("- [대기] 네이버 쇼핑(로그인할 일): 로그인을 기다린다 key=handoff:1");
        WorkTreeLine refused = new WorkTreeLine(WorkTreeColumn.WAITING, WorkTreeKind.APPROVAL, false, "메일 보내기", WorkTreeWait.APPROVAL, null,
            "메일 보내기", "policy_denied", false, null, null, null, null, "approval:2");
        assertThat(refused.text()).contains("정책상 실행할 수 없어 사용자가 닫기를 기다린다");
        WorkTreeLine retry = new WorkTreeLine(WorkTreeColumn.WAITING, WorkTreeKind.APPROVAL, false, "메일 보내기", WorkTreeWait.APPROVAL, null,
            "메일 보내기", "not_executable", true, null, null, null, null, "approval:3");
        assertThat(retry.text()).contains("다시 시도하거나 닫기를 기다린다");
    }


    @Test
    @DisplayName("제목의 줄바꿈은 한 칸으로 접고 너무 긴 제목은 잘라 말줄임표를 붙인다")
    void foldsTitle() {
        String longTitle = "가".repeat(100);
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.FOLLOW_UP, false, "첫 줄\n\n둘째 줄", WorkTreeWait.FOLLOW_UP, null, null,
            null, null, null, "follow-up:1").text()).startsWith("- [대기] 첫 줄 둘째 줄(할 일)");
        assertThat(line(WorkTreeColumn.WAITING, WorkTreeKind.FOLLOW_UP, false, longTitle, WorkTreeWait.FOLLOW_UP, null, null, null, null,
            null, "follow-up:1").text()).contains("가".repeat(WorkTreeLine.TEXT_LIMIT) + "…(할 일)");
    }


    private static WorkTreeLine line(WorkTreeColumn column, WorkTreeKind kind, boolean bigWork, String title, WorkTreeWait wait, String label,
        Integer done, Integer total, LocalDateTime due, String progress, String key) {
        return new WorkTreeLine(column, kind, bigWork, title, wait, null, label, null, false, done, total, due, progress, key);
    }
}
