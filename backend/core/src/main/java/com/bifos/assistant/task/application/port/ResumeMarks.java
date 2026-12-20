package com.bifos.assistant.task.application.port;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * [이어 하기] 를 누른 곳의 표시 저장소다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」). 아침 브리핑 답의 항목과 할 일 보드 대기 카드가
 * 구현한다.
 *
 * <p>판정과 다시 시키기 흐름(멈춘 자리 글, 넘기기 닫기, 대기 줄 넣기, 실패 알림 줄)은 {@code BriefingResume} 이 한 벌로 갖고, 누른 표시를 어디에 어떻게 적는지만
 * 여기서 나눈다. 잠금 순서는 늘 요청자의 사용자 줄이 먼저다. {@code BriefingResume} 이 사용자 줄을 잠근 트랜잭션 안에서 {@link #lockedItem},
 * {@link #mark}, {@link #settle} 을 부른다(rule-68).
 */
public interface ResumeMarks {

    /** 처음 찾은 일이다. 잠금 밖 첫 판정에 쓴다. */
    ResumeItems.Item item();


    /** 그 일을 이미 다시 시켰는가. 두 곳이 서로의 「다시 시킴」 을 이어 가는 중으로 본다. */
    boolean resumed(ResumeItems.Item item);


    /** 사용자 줄을 잠근 트랜잭션 안에서 부른다. 자기 줄이 있으면 더 잠그고, 지금 표시를 반영한 일을 다시 읽는다. 없어졌으면 비어 있다. */
    Optional<ResumeItems.Item> lockedItem();


    /** {@link #lockedItem} 과 같은 트랜잭션에서 다시 시킨 표시를 적는다. */
    void mark(ResumeItems.Item item, Instant now);


    /** 사용자 줄을 잠근 새 트랜잭션에서 부른다. 놓은 멈춤의 열쇠를 적고, {@code clear} 면 다시 시킨 표시를 비운다. 놓은 열쇠는 남긴다. */
    void settle(List<String> released, boolean clear);


    /** 같은 곳을 다시 읽은 표시 저장소다. 놓으려던 넘기기가 그사이 닫혔을 때 처음부터 한 번 다시 판정한다. */
    ResumeMarks reload();


    /** 다시 시키는 글을 넣을 기본 대화다. */
    Long conversationId();


    /** 대기 글에 붙여 취소와 「멈춘 일 기록」 구역이 이 표시를 다시 찾는 참조다. */
    ResumeRef ref();
}
