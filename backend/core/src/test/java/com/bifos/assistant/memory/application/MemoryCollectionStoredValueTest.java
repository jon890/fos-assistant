package com.bifos.assistant.memory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 저장된 {@code MEMORY_COLLECTIONS} 값을 읽는 규칙을 Spring 과 DB 없이 확인한다(ADR-052). 줄을 실제로 읽는 길은 통합 검사가 본다. */
class MemoryCollectionStoredValueTest {

    private final InstallationSettingStore settings = mock(InstallationSettingStore.class);
    private final MemoryCollectionService service = new MemoryCollectionService(settings);


    @Test
    @DisplayName("줄이 없으면 기본 collection 일곱 개와 개인 지식을 순서대로 받고 아무것도 저장하지 않는다")
    void missingRowGivesSevenDefaultsWithoutSaving() {
        when(settings.read(InstallationSetting.MEMORY_COLLECTIONS)).thenReturn(Optional.empty());

        List<MemoryCollection> first = service.collections();
        List<MemoryCollection> second = service.collections();

        assertThat(first)
            .extracting(MemoryCollection::key)
            .containsExactly("core", "career", "learning", "health", "finance", "home", "identity", "knowledge");
        assertThat(first).extracting(MemoryCollection::displayName)
            .containsExactly("기본", "커리어", "학습", "건강", "재무", "집", "신원", "개인 지식");
        assertThat(second).isEqualTo(first);
        // 읽기만 했고 쓰기나 잠금 읽기는 부르지 않았다
        verify(settings, times(2)).read(InstallationSetting.MEMORY_COLLECTIONS);
        verifyNoMoreInteractions(settings);
    }


    @Test
    @DisplayName("줄이 있으면 저장된 목록을 저장된 순서대로 낸다")
    void storedListKeepsItsOrder() {
        when(settings.read(InstallationSetting.MEMORY_COLLECTIONS)).thenReturn(Optional.of("""
            {"version":1,"collections":[{"key":"home","name":"우리 집"},{"key":"core","name":"기본"}]}"""));

        assertThat(service.collections())
            .containsExactly(new MemoryCollection("home", "우리 집"), new MemoryCollection("core", "기본"), MemoryCollection.KNOWLEDGE);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "not json",
        "null",
        "{}",
        """
            {"version":2,"collections":[{"key":"core","name":"기본"}]}""",
        """
            {"version":1}""",
        """
            {"version":1,"collections":[]}""",
        """
            {"version":1,"collections":[{"key":"core","name":"기본"},{"key":"core","name":"또 기본"}]}""",
        """
            {"version":1,"collections":[{"key":"core"}]}""",
        """
            {"version":1,"collections":[{"key":" ","name":"기본"}]}""",
        """
            {"version":1,"collections":[null]}"""})
    @DisplayName("모르는 버전이거나 형식이 깨진 값은 기본 목록으로 대신하지 않고 오류로 올린다")
    void brokenStoredValueFailsInsteadOfFallingBackToDefaults(String stored) {
        when(settings.read(InstallationSetting.MEMORY_COLLECTIONS)).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.collections()).isInstanceOf(IllegalStateException.class);
    }
}
