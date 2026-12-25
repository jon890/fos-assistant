package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Set;

/**
 * 비서의 루트 turn 지시에 넣는 「지금 맡았거나 챙기는 일」 구역을 내는 port 다(docs/features/agent/work-tree/design.md 의 「매 실행 구역(PR1)」).
 *
 * <p>{@code chat} 은 {@code connector} 보다 아래라 작업 보드를 조립하는 {@code worktree} 를 부르지 못한다. {@code worktree} 가 구현한다.
 */
public interface OpenWorkSection {

    /** 구역의 제목 줄이다. 보낸 지침의 절별 글자 수를 셀 때 쓴다. 구현이 내는 제목과 같은지는 {@code WorkTreeSectionTest} 가 본다. */
    String HEADING = "# 지금 맡았거나 챙기는 일";


    /**
     * @param user turn 의 요청자. 이 사람의 작업만 담는다
     * @param deliveredExecutionIds 이 turn 이 결과를 전하는 맡긴 실행. 그 실행이 묶인 카드는 구역에서 뺀다. 결과 입력이 같은 사실을 이미 준다
     * @return 지시 끝에 붙일 구역 글
     * @throws RuntimeException 만들지 못했을 때. 부르는 쪽이 구역 없이 turn 을 진행한다
     */
    String section(CurrentUser user, Set<Long> deliveredExecutionIds);
}
