package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelask.domain.type.ModelAskKind;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.function.Supplier;

/** 무엇 때문에 묻는가. 모델을 고르는 방법, 실행 줄의 자리와 session, 자리별 규칙({@link ModelAskKind})이 여기서 정해진다. */
public sealed interface ModelAskOrigin {

    ModelAskKind kind();


    /** 원래 실행 없이 그 에이전트로 새로 도는 물음이다. */
    sealed interface Detached extends ModelAskOrigin {

        Agent agent();
    }

    /**
     * 화면 판단이다. 그 판단을 부른 실행의 에이전트와 provider 로 모델을 고르고, 그 실행의 트리로 도구 권한을 정한다.
     *
     * @param execution 판단을 부른 실행
     * @param child 도는 실행 안에서 부르는가. 참이면 자식 자리, 아니면 백그라운드 자리로 센다
     */
    record LoginScreen(AgentExecution execution, boolean child, ModelTier tier) implements ModelAskOrigin {

        @Override
        public ModelAskKind kind() {
            return ModelAskKind.LOGIN_JUDGE;
        }
    }

    /**
     * 답 중에 보낸 글의 판단이다. 실행 줄은 그 turn 루트의 자식이고, 모델을 정하지 못해도 남긴다.
     *
     * @param root 글을 보낼 때 돌던 turn 의 루트 실행
     * @param tier 판단 단계를 읽는다. 읽지 못하면 모델을 정하지 못한 것으로 남긴다
     */
    record MidTurnMessage(AgentExecution root, Supplier<ModelTier> tier) implements ModelAskOrigin {

        @Override
        public ModelAskKind kind() {
            return ModelAskKind.MID_TURN_JUDGE;
        }
    }

    /**
     * 대화방의 요약이다. 그 대화의 모델과 지금 session 으로 돌고 실행 줄은 대화 밖에 둔다.
     *
     * @param evaluation 품질 평가가 연 실행이라 하루 한도에서 뺀다
     */
    record RoomDayEnd(Agent agent, Conversation conversation, boolean evaluation) implements Detached {

        @Override
        public ModelAskKind kind() {
            return ModelAskKind.ROOM_SUMMARY;
        }
    }

    /**
     * 새 대화 화면의 추천 질문이다. 사용자 기본 모델로 session 없이 돈다.
     *
     * @param evaluation 품질 평가가 연 실행이라 하루 한도에서 뺀다
     */
    record StarterScreen(Agent agent, boolean evaluation) implements Detached {

        @Override
        public ModelAskKind kind() {
            return ModelAskKind.STARTER_SUGGESTION;
        }
    }

    /**
     * 품질 평가의 뜻 판정이다. 사용자 기본 모델로 평가가 만든 session 에서 돈다. session 은 만든 쪽이 지운다.
     */
    record EvaluationAnswer(Agent agent, String session) implements Detached {

        @Override
        public ModelAskKind kind() {
            return ModelAskKind.MEANING_JUDGE;
        }
    }
}
