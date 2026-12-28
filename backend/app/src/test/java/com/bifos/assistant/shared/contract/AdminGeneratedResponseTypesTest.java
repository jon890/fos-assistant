package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.admin.instruction.presentation.InstructionAdminController;
import com.bifos.assistant.admin.toolset.presentation.AgentToolAdminController;
import com.bifos.assistant.admin.toolset.presentation.ToolsetAdminController;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 관리자 모듈의 도구 묶음 컨트롤러가 계약에서 만든 타입만 돌려주는지 본다.
 * core 테스트는 admin 클래스를 보지 못하므로 여기 둔다.
 */
class AdminGeneratedResponseTypesTest {

    private static final String CONTRACT_PACKAGE = "com.bifos.assistant.shared.contract.";


    static Stream<Arguments> controllers() {
        return Stream.of(
            Arguments.of(AgentToolAdminController.class, "common"),
            Arguments.of(InstructionAdminController.class, "admin"),
            Arguments.of(ToolsetAdminController.class, "admin"));
    }


    @ParameterizedTest(name = "{0} 의 응답이 {1} 영역의 생성 타입이다")
    @DisplayName("관리자 도구 묶음 컨트롤러는 본문 없는 응답이 아니면 계약에서 만든 타입만 돌려준다")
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


    /** 목록 응답이면 그 원소 타입을 본다. */
    private static Class<?> bodyType(Type returned) {
        if (returned instanceof ParameterizedType parameterized && parameterized.getRawType() == List.class) {
            return (Class<?>)parameterized.getActualTypeArguments()[0];
        }
        return (Class<?>)returned;
    }
}
