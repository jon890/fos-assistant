package com.bifos.assistant.task.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteScope;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지시를 저장한 쪽마다 사용자가 정한 때가 어떻게 남는지 본다(docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」). */
class TaskInstructedByTest {

    private static final Instant FIRST = Instant.parse("2026-12-26T00:00:00Z");
    private static final Instant LATER = Instant.parse("2026-12-27T00:00:00Z");


    @Test
    @DisplayName("화면은 지시를 바꿨거나 때가 비어 있으면 지금을 적고, 이미 정한 지시를 그대로 저장하면 앞의 때를 둔다")
    void screenFillsWhenChangedOrEmpty() {
        Task task = task();
        task.instructedBy(InstructionSource.SCREEN, false, List.of(), FIRST);
        assertThat(task.userInstructedAt()).isEqualTo(FIRST);
        task.instructedBy(InstructionSource.SCREEN, false, List.of(), LATER);
        assertThat(task.userInstructedAt()).isEqualTo(FIRST);
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), LATER);
        assertThat(task.userInstructedAt()).isEqualTo(LATER);
    }


    @Test
    @DisplayName("사람의 메시지는 지시를 만들거나 바꿨을 때만 사용자의 글을 근거로 적고 확인은 묻지 않으며, 근거가 없으면 열지 않는다")
    void messageFillsOnlyWhenChanged() {
        Task task = task();
        task.instructedBy(InstructionSource.MESSAGE, false, List.of(), FIRST);
        assertThat(task.userInstructedAt()).isNull();
        task.instructedBy(InstructionSource.MESSAGE, true, List.of(7L), FIRST);
        assertThat(DirectedWriteScope.of(task)).isEqualTo(new DirectedWriteScope(true, true, true));
        assertThat(task.requestMessageIds()).containsExactly(7L);
        task.instructedBy(InstructionSource.SCREEN, false, List.of(), LATER);
        assertThat(task.requestMessageIds()).as("시각만 고친 저장은 근거를 지우지 않는다").containsExactly(7L);
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), LATER);
        assertThat(task.requestMessageIds()).isEmpty();

        task.instructedBy(InstructionSource.MESSAGE, true, List.of(), LATER);
        assertThat(DirectedWriteScope.of(task)).isEqualTo(new DirectedWriteScope(true, false, true));
    }


    @Test
    @DisplayName("비서가 지시를 바꾸면 비우고, 이름만 바꾸면 그대로 둔다")
    void assistantClearsWhenChanged() {
        Task task = task();
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), FIRST);
        task.instructedBy(InstructionSource.ASSISTANT, false, List.of(), LATER);
        assertThat(task.userInstructedAt()).isEqualTo(FIRST);
        task.instructedBy(InstructionSource.ASSISTANT, true, List.of(), LATER);
        assertThat(task.userInstructedAt()).isNull();
    }


    @Test
    @DisplayName("비서가 적은 지시는 화면에서 시각만 고친 저장이나 대화의 고치기로 열리지 않고, 화면에서 확인하거나 지시를 고칠 때만 열린다")
    void assistantInstructionOpensOnlyOnScreen() {
        Task confirmed = task();
        confirmed.instructedBy(InstructionSource.ASSISTANT, true, List.of(), FIRST);
        assertThat(confirmed.instructionUnconfirmed()).isTrue();
        confirmed.instructedBy(InstructionSource.SCREEN, false, List.of(), LATER);
        confirmed.instructedBy(InstructionSource.MESSAGE, true, List.of(), LATER);
        assertThat(confirmed.userInstructedAt()).isNull();
        assertThat(confirmed.instructionUnconfirmed()).isTrue();
        confirmed.instructionConfirmed(LATER);
        assertThat(confirmed.userInstructedAt()).isEqualTo(LATER);
        assertThat(confirmed.instructionUnconfirmed()).isFalse();

        Task edited = task();
        edited.instructedBy(InstructionSource.ASSISTANT, true, List.of(), FIRST);
        edited.instructedBy(InstructionSource.SCREEN, true, List.of(), LATER);
        assertThat(edited.userInstructedAt()).isEqualTo(LATER);
        assertThat(edited.instructionUnconfirmed()).isFalse();
    }


    @Test
    @DisplayName("화면에서 정한 지시를 확인하면 앞의 때를 두고, 지켜보기를 확인해도 저장한 부탁을 지우지 않는다")
    void confirmingKnownInstructionKeepsTime() {
        Task task = task();
        task.instructedBy(InstructionSource.SCREEN, true, List.of(), FIRST);
        task.instructionConfirmed(LATER);
        assertThat(task.userInstructedAt()).isEqualTo(FIRST);

        Task watch = Task.watch(1L, 2L, "표 지켜보기", "표가 나오면 알려 줘", List.of(7L));
        watch.instructionConfirmed(LATER);
        assertThat(watch.userInstructedAt()).isNull();
        assertThat(watch.requestMessageIds()).containsExactly(7L);
    }


    @Test
    @DisplayName("비서가 적은 지시에 사용자의 글이 있으면 그 글을 근거로 열리고, 근거 없이 다시 적으면 닫히며, 화면에서 정하면 근거를 비운다")
    void assistantInstructionOpensOnUserWords() {
        Task task = task();
        task.instructedBy(InstructionSource.ASSISTANT, true, List.of(7L), FIRST);
        assertThat(DirectedWriteScope.of(task)).isEqualTo(new DirectedWriteScope(true, true, true));
        assertThat(task.requestMessageIds()).containsExactly(7L);
        task.instructedBy(InstructionSource.MESSAGE, true, List.of(7L, 9L), LATER);
        assertThat(task.userInstructedAt()).isEqualTo(LATER);
        assertThat(task.requestMessageIds()).containsExactly(7L, 9L);
        assertThat(task.instructionUnconfirmed()).isTrue();

        task.instructedBy(InstructionSource.ASSISTANT, true, List.of(), LATER);
        assertThat(DirectedWriteScope.of(task).directed()).isFalse();
        assertThat(task.requestMessageIds()).isEmpty();

        task.instructedBy(InstructionSource.ASSISTANT, true, List.of(7L), FIRST);
        task.instructionConfirmed(LATER);
        assertThat(DirectedWriteScope.of(task)).isEqualTo(new DirectedWriteScope(true, true, false));
        assertThat(task.requestMessageIds()).isEmpty();
    }


    private static Task task() {
        return Task.create(1L, 2L, "메일 정리", "광고 메일을 보관해 줘", ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
    }
}
