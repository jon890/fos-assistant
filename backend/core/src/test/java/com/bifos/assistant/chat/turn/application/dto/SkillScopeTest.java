package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 본문에서 사람이 쓴 자리를 정하는 규칙을 본다(ADR-035). */
class SkillScopeTest {

    private static final Instant NOW = Instant.parse("2026-12-28T00:00:00Z");


    @Test
    @DisplayName("바로 보낸 글은 사람이 쓴 글일 때만 스킬을 찾는다")
    void sentTextIsSearchedOnlyWhenTyped() {
        assertThat(SkillScope.ofSent(TextSource.PERSON, false, "글")).isEqualTo(SkillScope.typed("글"));
        assertThat(SkillScope.ofSent(TextSource.BUTTON, false, "글")).isEqualTo(SkillScope.none());
        assertThat(SkillScope.ofSent(TextSource.CARD, false, "글")).isEqualTo(SkillScope.none());
    }


    @Test
    @DisplayName("합친 대기 글과 그렇게 저장한 질문은 단추와 이어 하기가 넣은 글을 건너뛰고 사람이 쓴 글의 스킬을 찾는다")
    void mergedTextSkipsPressedParts() {
        PendingMessages queue = PendingMessages.EMPTY
            .append("/shopping 단추", NOW, null, null, PlanEdit.NONE, TextSource.BUTTON, null, false)
            .append("/shopping 이어 하기", NOW, null, new ResumeRef(1L, "r1"))
            .append("영수증 /weekly-plan 정리", NOW);

        SkillScope queued = SkillScope.ofQueue(queue);

        assertThat(queued).isInstanceOfSatisfying(SkillScope.Typed.class, typed -> assertThat(SkillCommand.findEnabled(queue.merged(), typed, name -> true))
            .contains(new SkillCommand("weekly-plan", "/shopping 단추\n\n/shopping 이어 하기\n\n영수증  정리")));
        assertThat(SkillScope.ofQuestion(queue.questionText(), queue.questionParts())).as("다시 시도").isEqualTo(queued);
        assertThat(SkillScope.ofQuestion("경계와 다른 본문", queue.questionParts())).as("본문과 경계가 맞지 않음").isEqualTo(SkillScope.none());
    }


    @Test
    @DisplayName("다르게 하기에 직접 적은 스킬은 처음과 다시 시도에서 같고 할 일의 제목이나 단추가 만든 글은 적용하지 않는다")
    void directionCallsOnlyUserWrittenSkill() {
        UUID id = UUID.randomUUID();
        for (ResumeRef subject : new ResumeRef[] {ResumeRef.followUp(id), ResumeRef.proposal(id)}) {
            PendingMessages queue = PendingMessages.EMPTY
                .append("/shopping 시작 글", NOW, null, subject)
                .append("/weekly-plan 정리", NOW, null, ResumeRef.direction(id));
            SkillScope queued = SkillScope.ofQueue(queue);
            SkillScope retried = SkillScope.ofQuestion(queue.questionText(), SentParts.decode(queue.questionParts().encode()));

            assertThat(calledIn(queue.merged(), queued)).as("처음").contains("weekly-plan");
            assertThat(calledIn(queue.questionText(), retried)).as("다시 시도").contains("weekly-plan");
            assertThat(queued).isEqualTo(retried);
        }
        for (TextSource source : new TextSource[] {TextSource.BUTTON, TextSource.CARD}) {
            PendingMessages queue = PendingMessages.EMPTY
                .append("/shopping 시작 글", NOW, null, ResumeRef.proposal(id))
                .append("/weekly-plan 단추", NOW, null, ResumeRef.direction(id), PlanEdit.NONE, source, null, false);
            assertThat(SkillScope.ofQueue(queue)).isEqualTo(SkillScope.none());
            assertThat(SkillScope.ofQuestion(queue.questionText(), queue.questionParts())).isEqualTo(SkillScope.none());
        }
    }


    @Test
    @DisplayName("앞 글에 닫지 않은 코드 블록이 있어도 함께 보내는 뒤 글의 스킬을 찾고, 다시 시도해도 같다. 한 글 안의 코드 블록 뒤는 찾지 않는다")
    void openCodeBlockDoesNotHideNextMessage() {
        PendingMessages queue = PendingMessages.EMPTY.append("이 오류 봐 줘\n```\nnpm ERR! /shopping", NOW).append("영수증 /weekly-plan 정리", NOW);

        assertThat(calledIn(queue.merged(), SkillScope.ofQueue(queue))).as("함께 보낸 대기 글").contains("weekly-plan");
        assertThat(calledIn(queue.questionText(), SkillScope.ofQuestion(queue.questionText(), queue.questionParts()))).as("다시 시도").contains("weekly-plan");
        String alone = "이 오류 봐 줘\n```\nnpm ERR!\n\n영수증 /weekly-plan 정리";
        assertThat(calledIn(alone, SkillScope.typed(alone))).as("한 글").isEmpty();
    }


    @Test
    @DisplayName("질문 카드의 답은 바로 보내거나 대기 줄을 거치거나 다시 시도해도 본문의 맨 앞에 적은 스킬만 찾는다")
    void cardAnswerIsSearchedOnlyAtTheStart() {
        String middle = "가게: /shopping 에서";
        String leading = "/shopping 가게";

        for (Long verified : new Long[] {null, 7L}) {
            PendingMessages first = answered(PendingMessages.EMPTY, middle, verified);
            PendingMessages start = answered(PendingMessages.EMPTY, leading, verified);
            PendingMessages second = answered(PendingMessages.EMPTY.append("앞 글", NOW), leading, verified);

            assertThat(calledIn(first.merged(), SkillScope.ofQueue(first))).as("대기 글의 중간").isEmpty();
            assertThat(calledIn(start.merged(), SkillScope.ofQueue(start))).as("대기 글의 맨 앞").contains("shopping");
            assertThat(calledIn(second.merged(), SkillScope.ofQueue(second))).as("다른 글 뒤의 답").isEmpty();
            assertThat(SkillScope.ofQuestion(first.questionText(), SentParts.decode(first.questionParts().encode()))).as("저장한 뒤 다시 시도")
                .isEqualTo(SkillScope.ofQueue(first));
        }
        assertThat(calledIn(middle, SkillScope.ofSent(TextSource.PERSON, true, middle))).as("바로 보낸 글의 중간").isEmpty();
        assertThat(calledIn(leading, SkillScope.ofSent(TextSource.PERSON, true, leading))).as("바로 보낸 글의 맨 앞").contains("shopping");
        assertThat(SkillScope.ofQuestion(middle, SentParts.ofCardAnswer(null, false, middle, NOW)))
            .isEqualTo(SkillScope.ofSent(TextSource.PERSON, true, middle));
    }


    private static PendingMessages answered(PendingMessages queue, String text, Long executionId) {
        return queue.append(text, NOW, executionId == null ? null : 9L, null, PlanEdit.NONE, TextSource.PERSON, null, false, Followed.ofCardAnswer(executionId));
    }


    private static Optional<String> calledIn(String text, SkillScope scope) {
        return scope instanceof SkillScope.Typed typed ? SkillCommand.findEnabled(text, typed, name -> true).map(SkillCommand::name) : Optional.empty();
    }


    @Test
    @DisplayName("저장한 질문이 예약 작업의 지시면 맨 앞만 보고, 서버가 남긴 다른 글이면 찾지 않는다")
    void storedServerTextIsNotTyped() {
        assertThat(SkillScope.ofQuestion("글", null)).isEqualTo(SkillScope.typed("글"));
        assertThat(SkillScope.ofQuestion("글", SentParts.ofSchedule("글", NOW))).isEqualTo(new SkillScope.ScheduledInstruction());
        assertThat(SkillScope.ofQuestion("글", SentParts.ofServer("글", NOW))).isEqualTo(SkillScope.none());
    }
}
