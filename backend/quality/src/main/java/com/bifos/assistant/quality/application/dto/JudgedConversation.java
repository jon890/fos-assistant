package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Instant;
import java.util.UUID;

/**
 * 판정할 대화와, 그 대화에서 어디부터 볼지다.
 *
 * @param lastCard 마지막으로 누른 승인 줄. 누른 줄이 없으면 null
 * @param toolsFrom 도구를 보기 시작할 루트의 차례(0부터). 앞 답만 기다린 준비 차례의 도구를 뺀다
 * @param lastTurnFrom 마지막 차례가 연 첫 루트의 차례(0부터)
 * @param trail 실행기가 한 차례 동작의 자취. 실행기가 돌린 대화가 아니면 null
 * @param since 저장한 로그인의 변화를 볼 기준 시각. 그 기대를 보지 않으면 null 이어도 된다
 */
public record JudgedConversation(
    CurrentUser user, Long id, UUID publicId, UUID lastCard, int toolsFrom, int lastTurnFrom, EvalActionTrail trail, Instant since) {

    /** 차례 경계를 모르는 대화다. 도구와 마지막 차례 기대 모두 대화 전체를 본다. */
    public static JudgedConversation whole(CurrentUser user, Long id, UUID publicId, Instant since) {
        return new JudgedConversation(user, id, publicId, null, 0, 0, null, since);
    }
}
