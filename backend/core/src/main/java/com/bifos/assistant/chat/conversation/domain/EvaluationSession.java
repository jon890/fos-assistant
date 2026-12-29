package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.model.domain.ModelChoice;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * 평가 대화의 자리다. {@code conversation.evaluation_session} 에 JSON 으로 둔다(docs/features/admin/admin-eval-service/design.md 의 「자리의 저장과 끊김」).
 *
 * <p>평가 전용 사용자의 대화만 갖는다. 서버가 다시 떠도 고정한 모델과 비울 것이 여기 남는다.
 *
 * @param deleteAfter 남긴 대화를 지울 때. 아직 정하지 않았거나 지우지 않는 기본 대화방이면 null
 * @param uncleaned 아직 비우지 않은 것. 주인마다 한 줄이고 다 비우면 없앤다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EvaluationSession(Instant deleteAfter, List<Uncleaned> uncleaned) {

    static final EvaluationSession EMPTY = new EvaluationSession(null, List.of());


    public EvaluationSession {
        uncleaned = uncleaned == null ? List.of() : List.copyOf(uncleaned);
    }


    public static EvaluationSession empty() {
        return EMPTY;
    }


    /** 그 주인의 줄이다. */
    public Optional<Uncleaned> of(UUID owner) {
        return uncleaned.stream().filter(line -> line.owner().equals(owner)).findFirst();
    }


    /** 이 대화의 실행을 고정한 모델이다. 앞 주인을 비우지 못해 고정이 둘이면 가장 나중에 붙은 것이다. 고정한 주인을 비우면 없어진다. */
    public Optional<ModelChoice> pinned() {
        return uncleaned.stream().map(Uncleaned::model).filter(Objects::nonNull).reduce((earlier, later) -> later);
    }


    /** 그 주인의 줄을 더한다. 이미 있으면 그대로 둔다. */
    public EvaluationSession heldBy(UUID owner, Instant since, ModelChoice model) {
        return of(owner).isPresent() ? this
            : new EvaluationSession(deleteAfter, Stream.concat(uncleaned.stream(), Stream.of(new Uncleaned(owner, since, model, List.of()))).toList());
    }


    /** 그 주인이 대화 밖에 만든 것을 더한다. 줄이 이미 없으면 새로 만든다. */
    public EvaluationSession made(UUID owner, MadeThing thing, Instant now) {
        return heldBy(owner, now, null).withLines(line -> line.owner().equals(owner) ? line.with(thing) : line);
    }


    /** 그 주인의 모델 고정만 푼다. 비울 것은 남는다. */
    public EvaluationSession unpinned(UUID owner) {
        return withLines(line -> line.owner().equals(owner) ? new Uncleaned(owner, line.since(), null, line.made()) : line);
    }


    /** 그 주인의 줄을 없앤다. */
    public EvaluationSession cleaned(UUID owner) {
        return new EvaluationSession(deleteAfter, uncleaned.stream().filter(line -> !line.owner().equals(owner)).toList());
    }


    /** 지울 때를 적는다. 이미 적혀 있으면 바꾸지 않는다. */
    public EvaluationSession deletedAfter(Instant at) {
        return deleteAfter != null ? this : new EvaluationSession(at, uncleaned);
    }


    /** 지울 때가 지났는가. */
    public boolean due(Instant now) {
        return deleteAfter != null && !deleteAfter.isAfter(now);
    }


    private EvaluationSession withLines(UnaryOperator<Uncleaned> change) {
        return new EvaluationSession(deleteAfter, uncleaned.stream().map(change).toList());
    }


    /**
     * 주인 하나가 이 대화에서 아직 비우지 않은 것이다. 기본 대화방은 배포 뒤 확인과 시나리오가 함께 쓰므로 자기 주인의 줄만 비우고 없앤다.
     *
     * @param owner 평가 실행의 공개 번호({@code eval_run.public_id})
     * @param since 이 주인이 대화를 쓰기 시작한 때. 대화 번호가 없는 예약 작업을 이때 뒤로 찾는다
     * @param model 이 주인이 고정한 모델. 고정하지 않았으면 null
     * @param made 대화 밖에 만든 것
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Uncleaned(UUID owner, Instant since, ModelChoice model, List<MadeThing> made) {

        public Uncleaned {
            made = made == null ? List.of() : List.copyOf(made);
        }


        private Uncleaned with(MadeThing thing) {
            return made.contains(thing) ? this : new Uncleaned(owner, since, model, Stream.concat(made.stream(), Stream.of(thing)).toList());
        }
    }

    /**
     * 대화 밖에 만든 것 하나다. 종류와 되돌리는 길은 품질 모듈이 갖는다.
     *
     * @param kind 종류
     * @param id 그 종류 안에서 찾을 값
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MadeThing(String kind, String id) {
    }
}
