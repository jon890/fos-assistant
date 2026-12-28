package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 답이 도는 중 입력창 글을 그 대화의 루트 실행에 끼워 넣는 입구다(ADR-20261116 / run-steer).
 *
 * <p>어느 글을 판단할지만 여기서 정한다. 끼울 수 있는 turn 인지, 런타임에 보내고 결과를 저장하는 차례, turn 끝 정리와의 잠금은 {@link TurnSteers} 가 갖는다.
 */
@Slf4j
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
        // 판단 대상을 물으면 준비 중인 답이 이 글의 판단을 기다린다. 판단하지 않을 글은 묻기 전에 거른다
        if (!midTurn.enabledFor(conversation.userId()) || !requested || callsSkill(conversation, text)) {
            return Optional.empty();
        }
        return steers.judgmentTarget(conversation.id());
    }


    /** 켜진 스킬을 부르는 글인가. 스킬 목록을 읽지 못하면 부르는 글로 보고 끼우지 않는다. 글은 대기열에 남고 다음 차례가 다시 확인한다. */
    private boolean callsSkill(Conversation conversation, String text) {
        try {
            return SkillCommand.findEnabled(text, name -> enabledSkills(conversation).contains(name)).isPresent();
        } catch (RuntimeException ex) {
            log.warn("켜진 스킬을 읽지 못해 글을 끼우지 않고 대기 줄에 둔다 conversationId={}", conversation.id(), ex);
            return true;
        }
    }


    private Set<String> enabledSkills(Conversation conversation) {
        return skillCommands.enabledNames(agents.requireById(conversation.agentId()));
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
