package com.bifos.assistant.chat.reply.application.port;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;

/**
 * 아침 브리핑과 할 일 보드 대기 카드의 [이어 하기] 로 보낸 글이 든 turn 입력에 넣을 「멈춘 일 기록」 구역을 묻는다(docs/features/proactive/resume-yesterday/design.md
 * 의 「다시 시키기(PR2)」 5번, docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」). {@code chat} 은 브리핑과 멈춘 일을 모르므로
 * {@code task} 가 구현하고 참조의 종류로 나눈다.
 *
 * <p>turn 입력을 만드는 {@code chat.turn} 이 층 순서에서 {@code chat.nextturn} 을 부를 수 없어 답장 구역을 만드는 이 하위 기능에 둔다.
 */
public interface ResumeRecords {

    /**
     * 글마다의 브리핑 답 항목이나 탭 카드를 기록 구역 하나로 만든다. 구역은 메시지에 남기지 않고 실행 입력에만 들어간다.
     *
     * @param conversationId 그 turn 의 대화. 브리핑 답이 이 대화에 있어야 기록을 만든다
     * @param refs [이어 하기] 로 보낸 글의 참조. 줄 순서다
     * @return 남길 것이 없으면 빈 글
     */
    String sectionOf(CurrentUser user, Long conversationId, List<ResumeRef> refs);


    /**
     * 지켜보기의 [이어서 하기] 로 보낸 글이 대신하는 처음 부탁의 원문이다. 조건을 바꾼 글까지 보낸 순서다. 그 단추 글에는 모델이 지은 작업 이름만 있어, 구매 담당에게 사용자의 요청
     * 원문으로 이것을 준다.
     *
     * @return 지켜보기의 참조가 아니거나, 글이 하나라도 지워졌거나 읽을 수 없으면 빈 목록
     */
    List<String> requestOf(Long userId, Long conversationId, ResumeRef ref);


    /**
     * 그 단추로 이어 가는 글의 답이 바깥 서비스를 보기만 하는가. 새 일을 고른 단추(할 일의 「지금 하기」, 지켜보기의 이어서 하기)면 거짓이다. 하던 일을 이어 가는 단추면 멈춘 일을 처음 연
     * 실행을 따르고, 그 실행을 확인하지 못하면 참이다. 던지지 않는다.
     */
    boolean viewOnly(CurrentUser user, Long conversationId, ResumeRef ref);


    /**
     * 그 글이 든 turn 의 루트 실행이 생겼다. Hermes 로 보내기 전에 부른다. 브리핑의 웹 서비스 로그인 줄에서 온 글이면 그 실행의 브라우저 범위를 그 서비스 하나로
     * 두려고 실행 번호를 항목에 적는다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과 이어 하기(PR3)」). 던지지 않는다.
     */
    default void started(CurrentUser user, Long conversationId, List<ResumeRef> refs, Long rootExecutionId) {
    }
}
