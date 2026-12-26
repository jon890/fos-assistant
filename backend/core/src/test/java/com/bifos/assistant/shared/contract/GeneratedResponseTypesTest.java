package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.presentation.AgentToolController;
import com.bifos.assistant.chat.turn.presentation.MemoryUseController;
import com.bifos.assistant.finishedwork.presentation.FinishedWorkController;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionController;
import com.bifos.assistant.connector.connection.presentation.ConnectorConnectionController;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthController;
import com.bifos.assistant.connector.offer.presentation.ProductOfferController;
import com.bifos.assistant.followup.presentation.ConversationFollowUpController;
import com.bifos.assistant.followup.presentation.FollowUpController;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.memory.presentation.MemoryDocumentController;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeController;
import com.bifos.assistant.worktree.presentation.WorkTreeController;
import com.bifos.assistant.shared.contract.chat.RoomFollowUpView;
import com.bifos.assistant.shared.contract.common.ActionView;
import com.bifos.assistant.shared.contract.common.FollowUpChatStartView;
import com.bifos.assistant.shared.contract.common.FollowUpConfirmView;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 계약에서 응답 record 를 만드는 영역(2단계)의 컨트롤러가 응답을 직접 쓴 타입으로 내지 않는지 본다(스펙 REQ6).
 * 영역을 옮기는 PR 이 그 영역의 컨트롤러와 생성 패키지를 한 줄씩 더한다.
 */
class GeneratedResponseTypesTest {

    private static final String CONTRACT_PACKAGE = "com.bifos.assistant.shared.contract.";


    static Stream<Arguments> controllers() {
        return Stream.of(
            Arguments.of(FollowUpController.class, "common"),
            Arguments.of(ProductOfferController.class, "common"),
            Arguments.of(ConnectorConnectionController.class, "connectors"),
            Arguments.of(ConnectorOAuthController.class, "connectors"),
            Arguments.of(MemoryController.class, "memory"),
            Arguments.of(MemoryDocumentController.class, "memory"),
            Arguments.of(TaskKnowledgeController.class, "memory"),
            Arguments.of(MemoryUseController.class, "memory"),
            Arguments.of(FinishedWorkController.class, "chat"),
            Arguments.of(WorkTreeController.class, "agent"),
            Arguments.of(AgentToolController.class, "common"));
    }


    @ParameterizedTest(name = "{0} 의 응답이 {1} 영역의 생성 타입이다")
    @DisplayName("2단계를 마친 영역의 컨트롤러는 본문 없는 응답이 아니면 계약에서 만든 타입만 돌려준다")
    @MethodSource("controllers")
    void handlersReturnGeneratedTypes(Class<?> controller, String area) {
        List<Method> handlers = Arrays.stream(controller.getDeclaredMethods())
            .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
            .toList();

        assertThat(handlers).as("%s 의 요청 처리 메서드", controller.getSimpleName()).isNotEmpty();
        assertThat(handlers)
            .allSatisfy(method -> assertThat(bodyType(method.getGenericReturnType()))
                .as("%s.%s 의 응답 타입", controller.getSimpleName(), method.getName())
                .satisfiesAnyOf(
                    type -> assertThat(type).isEqualTo(void.class),
                    type -> assertThat(type.getPackageName()).isEqualTo(CONTRACT_PACKAGE + area)));
    }


    @Test
    @DisplayName("승인 목록과 승인·거절·확인 응답은 공통 계약에서 만든 승인 줄을 돌려준다")
    void actionHandlersReturnGeneratedRows() {
        assertThat(Arrays.stream(ConnectorActionController.class.getDeclaredMethods())
            .filter(method -> List.of("list", "approve", "reject", "acknowledge").contains(method.getName())))
                .isNotEmpty()
                .allSatisfy(method -> assertThat(bodyType(method.getGenericReturnType())).isEqualTo(ActionView.class));
    }


    @Test
    @DisplayName("대화별 할 일과 확인 카드, 대화에서 시작한 제안 목록은 각각 대화 계약과 공통 계약의 응답을 돌려준다")
    void conversationFollowUpHandlersReturnGeneratedRows() throws NoSuchMethodException {
        var controller = ConversationFollowUpController.class;
        assertThat(bodyType(controller.getMethod("list", UUID.class).getGenericReturnType()))
            .isEqualTo(RoomFollowUpView.class);
        assertThat(bodyType(controller.getMethod("confirms", UUID.class).getGenericReturnType()))
            .isEqualTo(FollowUpConfirmView.class);
        assertThat(bodyType(controller.getMethod("chatStarts", UUID.class).getGenericReturnType()))
            .isEqualTo(FollowUpChatStartView.class);
    }


    /** 목록 응답이면 그 원소 타입을 본다. */
    private static Class<?> bodyType(Type returned) {
        if (returned instanceof ParameterizedType parameterized && parameterized.getRawType() == List.class) {
            return (Class<?>)parameterized.getActualTypeArguments()[0];
        }
        return (Class<?>)returned;
    }
}
