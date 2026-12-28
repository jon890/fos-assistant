package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 답이 도는 중 입력창 글을 그 대화의 루트 실행에 끼워 넣는 입구다(ADR-20261116 / run-steer).
 *
 * <p>어느 글을 판단할지만 여기서 정한다. 끼울 수 있는 turn 인지, 런타임에 보내고 결과를 저장하는 차례, turn 끝 정리와의 잠금은 {@link TurnSteers} 가 갖는다.
 */
@Service
@RequiredArgsConstructor
public class SteerService {

    private final MidTurnSwitch midTurn;
    private final TurnSteers steers;
    private final AgentService agents;
    private final SkillCommandCatalog skillCommands;


    /**
     * 이 글을 판단할 수 있으면 그때 도는 turn 의 루트 실행 번호를 준다(mid-turn-message 설계 「판단할 글」). 기능이 그 사용자에게 켜졌고, 입력창 글이고, 스킬
     * 커맨드가 아니고, 판단 대상 차례가 돈다. 가리킨 메시지와 [이어 하기] 와 줄이 멈췄는지는 더하는 쪽이 본다.
     *
     * @param requested 화면이 입력창에 쓴 글이라고 표시했다. 카드 답과 다른 출처는 표시하지 않는다
     */
    public Optional<JudgmentTarget> judgeRoot(Conversation conversation, String text, boolean requested) {
        if (!midTurn.enabledFor(conversation.userId()) || !requested) {
            return Optional.empty();
        }
        return steers.judgmentTarget(conversation.id()).filter(target -> SkillCommand.findEnabled(
            text, name -> skillCommands.enabledNames(agents.requireById(conversation.agentId())).contains(name)).isEmpty());
    }


    /** 그 대화에서 지금 도는 판단 대상 turn 의 루트 실행이다. 없으면 빈 값이다. 「지금 반영」 이 쓴다. */
    public Optional<Long> runningRoot(Long conversationId) {
        return steers.acceptingRoot(conversationId);
    }


    /**
     * 더한 대기 글을 끼워 넣는다. 「끼우는 중」 표시가 이미 붙은 글이다. turn 이 그 사이 바뀌었거나 정리됐으면 거절과 같이 대기열로 둔다. {@code expectedRoot} 가
     * 있으면 그 루트 실행의 turn 일 때만 보낸다.
     */
    public void steer(Conversation conversation, Long pendingId, String text, Long userId, Long expectedRoot) {
        steers.steer(conversation, pendingId, text, userId, expectedRoot);
    }
}
