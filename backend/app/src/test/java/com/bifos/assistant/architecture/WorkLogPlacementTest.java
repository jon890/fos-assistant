package com.bifos.assistant.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;

/**
 * 작업 기록 줄을 바꾸는 길이 넣기, 결과 채우기, 원문 지우기, 사용자 줄 지우기뿐인지 본다(ADR-20261203 / work-log, 설계 open-agent-tools DECISION4).
 *
 * <p>DB 트리거 대신 코드 경로를 막는다. 길을 더하려면 이 목록과 ADR 을 함께 고친다.
 */
@Tag("architecture")
class WorkLogPlacementTest {

    private static final Set<String> MODIFYING = Set.of("settle", "settleBySource", "settleExecution", "eraseRaw", "deleteByUser");
    private static final Set<String> READS_AND_INSERT = Set.of("saveAndFlush", "findByUserIdAndSourceKey", "findSettled", "countByExecutionIdInAndKindIn");


    @Test
    @DisplayName("worklog 밖의 클래스는 작업 기록 저장소와 엔티티 생성을 쓰지 못한다")
    void repositoryStaysInsideWorkLog() {
        noClasses().that().resideOutsideOfPackage("com.bifos.assistant.worklog..")
            .should().dependOnClassesThat().areAssignableTo(WorkLogRepository.class)
            .check(ArchitectureRulesTest.MAIN);
        noClasses().that().resideOutsideOfPackage("com.bifos.assistant.worklog..")
            .should().callMethod(WorkLog.class, "started", Long.class, Long.class, String.class, UUID.class, Long.class,
                WorkLogKind.class, String.class, String.class, String.class,
                Instant.class, String.class, Long.class)
            .check(ArchitectureRulesTest.MAIN);
    }


    @Test
    @DisplayName("저장소가 여는 메서드는 넣기와 키 조회, 정한 읽기와 세기, 조건부 갱신과 삭제뿐이다")
    void repositoryOpensOnlyAgreedPaths() {
        Set<String> declared = Arrays.stream(WorkLogRepository.class.getDeclaredMethods())
            .filter(method -> !method.isSynthetic() && !Modifier.isStatic(method.getModifiers()))
            .map(Method::getName)
            .collect(Collectors.toSet());
        Set<String> modifying = Arrays.stream(WorkLogRepository.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(Modifying.class))
            .map(Method::getName)
            .collect(Collectors.toSet());
        assertThat(WorkLogRepository.class.getInterfaces()).extracting(Class::getName)
            .containsExactly("org.springframework.data.repository.Repository");
        assertThat(modifying).isEqualTo(MODIFYING);
        assertThat(declared).containsExactlyInAnyOrderElementsOf(
            Stream.concat(MODIFYING.stream(), READS_AND_INSERT.stream()).toList());
    }


    @Test
    @DisplayName("작업 기록 엔티티에는 값을 바꾸는 공개 메서드가 없다")
    void entityHasNoMutators() {
        Set<String> mutators = Arrays.stream(WorkLog.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()))
            .filter(method -> method.getReturnType() == void.class || method.getParameterCount() > 0)
            .map(Method::getName)
            .collect(Collectors.toSet());
        assertThat(mutators).isEmpty();
    }
}
