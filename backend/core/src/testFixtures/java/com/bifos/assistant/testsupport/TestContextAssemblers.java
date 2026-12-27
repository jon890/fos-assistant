package com.bifos.assistant.testsupport;

import com.bifos.assistant.context.application.UserProfileInstructions;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.memory.config.MemoryEmbeddingProperties;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.application.dto.MemoryContextBudget;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.SharedInstructions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.context.config.ContextProperties;
import com.bifos.assistant.context.application.MemorySearchSection;
import com.bifos.assistant.context.config.MemorySearchSectionProperties;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryRelevance;
import com.bifos.assistant.memory.config.MemoryRelevanceProperties;
import com.bifos.assistant.memory.application.QueryEmbedder;
import java.time.Clock;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.mockito.Mockito;

/** 설정을 바꾼 조립기를 직접 만드는 테스트가 쓴다. 공통 지침은 고친 절이 없는 그룹의 기본값이다. 질문과 관련된 기억 구역은 기본 설정과 키워드 점수만 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestContextAssemblers {

    /** 고친 공통 지침이 없는 그룹의 사용자다. 실행 범위의 공통 지침만 보는 테스트가 요청자로 넘긴다. */
    public static final CurrentUser USER = new CurrentUser(1L, "user@example.com", "user", 1L, UserRole.MEMBER);


    /** 고친 절이 없는 그룹의 공통 지침이다. 모든 절이 기본값이다. */
    public static SharedInstructions sharedDefaults() {
        return new SharedInstructions(Mockito.mock(InstallationSettingStore.class), Mockito.mock(ServicePlaybooks.class), InstructionTestSupport.sets());
    }


    /** 그룹 설정 줄이 없는 그룹의 기본 예산으로 조립한다. */
    public static ContextAssembler of(MemoryService memories, ContextProperties properties, Clock clock) {
        return of(memories, properties, MemoryContextBudget.DEFAULTS, clock, ApplicationSettings.of(MemorySearchSectionProperties.class));
    }


    public static ContextAssembler of(
        MemoryService memories, ContextProperties properties, Clock clock, MemorySearchSectionProperties search) {
        return of(memories, properties, MemoryContextBudget.DEFAULTS, clock, search);
    }


    /** 요약 구역 예산과 기억 전체 상한을 정한 조립기다. 0 인 요약 예산은 요약 구역을 끈다. */
    public static ContextAssembler of(
        MemoryService memories, ContextProperties properties, MemoryContextBudget budget, Clock clock) {
        return of(memories, properties, budget, clock, ApplicationSettings.of(MemorySearchSectionProperties.class));
    }


    public static ContextAssembler of(
        MemoryService memories,
        ContextProperties properties,
        MemoryContextBudget budget,
        Clock clock,
        MemorySearchSectionProperties search) {
        MemorySearchSection section = new MemorySearchSection(
            MemoryRelevance.keywordOnly(ApplicationSettings.of(MemoryRelevanceProperties.class)), search, new QueryEmbedder(ApplicationSettings.of(MemoryEmbeddingProperties.class), null));
        return new ContextAssembler(memories, properties, groupId -> budget, clock, section, sharedDefaults(), UserProfileInstructions.none());
    }
}
