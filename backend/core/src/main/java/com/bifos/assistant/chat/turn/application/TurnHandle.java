package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.reply.application.dto.CardAnswer;
import com.bifos.assistant.chat.turn.domain.TurnRunRef;
import com.bifos.assistant.chat.turn.application.dto.CardFact;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.usage.execution.domain.TurnSlot;
import java.io.Closeable;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.AccessLevel;
import lombok.Getter;

/** 이 프로세스에서 도는 대화 turn 하나의 중지 상태다. 칸은 {@link TurnCancellation} 만 고친다. steer 칸은 {@link TurnSteers} 가 고친다. */
@Getter
public final class TurnHandle {
    final Long userId;
    final Long conversationId;
    final AtomicBoolean cancelled = new AtomicBoolean();
    final AtomicBoolean stopConfirmed = new AtomicBoolean();
    final AtomicBoolean finished = new AtomicBoolean();
    final AtomicBoolean stopped = new AtomicBoolean();
    /** 이 turn 이 닫혔고 중지로 끝났는지다. 대화 잠금을 풀기 직전에 {@link #stopped} 를 한 번 옮겨 적고 그 뒤로 바뀌지 않는다. */
    @Getter(AccessLevel.NONE)
    final CompletableFuture<Boolean> closedStopped = new CompletableFuture<>();
    final List<TurnRunRef> runs = new CopyOnWriteArrayList<>();
    volatile Long executionId;
    volatile Closeable stream;
    /** 아직 끝나지 않은 중지 요청의 수다. 실패한 요청은 이 수가 0 이 될 때만 취소 표시를 되돌린다. handle 잠금 안에서만 읽고 쓴다. */
    @Getter(AccessLevel.NONE)
    int activeStops;
    /** 겹친 중지 요청 가운데 실패해서 취소 표시를 되돌리려던 것이 있었다. 마지막 요청이 끝날 때 보고 지운다. handle 잠금 안에서만 읽고 쓴다. */
    @Getter(AccessLevel.NONE)
    boolean restoreRequested;
    /** 사용자가 단추를 눌러 멈췄다. 「그만해」 글과 겹쳐도 단추를 따라 대기하던 글을 보낸다. 취소 표시와 함께 되돌린다. handle 잠금 안에서만 읽고 쓴다. */
    @Getter(AccessLevel.NONE)
    boolean stoppedByButton;
    /** 「그만해」 글로 멈춰, 단추와 겹치지 않으면 기다리던 다른 글을 멈춰 둔다. 중지가 실패로 끝나도 단추와 겹치지 않았으면 남긴다. handle 잠금 안에서만 읽고 쓴다. */
    @Getter(AccessLevel.NONE)
    boolean holdPendingOnStop;
    volatile CompletableFuture<Boolean> firstStop = new CompletableFuture<>();
    volatile CompletableFuture<Void> streamGraceExpired = new CompletableFuture<>();

    /** 이 turn 의 루트 run 이다. steer 를 보낼 곳이다. 위임 run 이 섞이는 {@link #runs} 와 달리 {@code rekey} 가 비우지 않는다. */
    volatile TurnRunRef rootRun;
    /** 이 turn 의 종류다. steer 를 끼울 수 있는 turn 인지 가린다(ADR-20261116 / run-steer). */
    volatile TurnIntent intent;
    /** 지금 돌고 있는 Hermes 안 하위 에이전트의 수다. */
    final AtomicInteger openSubagents = new AtomicInteger();
    /** 끼우기와 turn 끝의 정리를 차례로 돌리는 잠금이다. 아래 steer 칸은 {@link TurnSteers} 만 고친다. */
    @Getter(AccessLevel.NONE)
    final Object steerLock = new Object();
    /** 끼운 글 받기를 닫았다. 그 뒤의 끼우기는 거절로 처리한다. {@link #steerLock} 안에서만 세운다. */
    @Getter(AccessLevel.NONE)
    volatile boolean steerClosed;
    /** 끼운 글을 묶는 루트 실행이다. 실행 줄을 만들기 전과 turn 끝의 정리 뒤에는 null 이다. */
    @Getter(AccessLevel.NONE)
    volatile Long steerRoot;
    /** 실행 번호가 붙기 전에 글을 받은 경우에만 제출을 판단 뒤로 미룬다. */
    @Getter(AccessLevel.NONE)
    final CompletableFuture<Long> rootReady = new CompletableFuture<>();
    @Getter(AccessLevel.NONE)
    final List<CompletableFuture<Void>> earlyJudgments = new ArrayList<>();
    @Getter(AccessLevel.NONE)
    final CompletableFuture<Void> stopRequested = new CompletableFuture<>();
    /** 이 turn 에서 끝난 run 의 결과다. 끝난 차례대로다. */
    @Getter(AccessLevel.NONE)
    final List<RunResult> steerRuns = new CopyOnWriteArrayList<>();
    /** 이 turn 이 도는 중 사용자가 카드에서 한 일을 알린 글이다. {@link #steerLock} 안에서만 읽고 쓴다. */
    @Getter(AccessLevel.NONE)
    final List<CardFact> cardFacts = new ArrayList<>();

    /** 시작 사건은 왔고 끝 사건은 아직 오지 않은 도구 호출의 번호다({@link TurnSteers#observed}). 비었으면 도구가 도는지 모르거나 돌지 않는다. */
    @Getter(AccessLevel.NONE)
    final Set<String> runningTools = ConcurrentHashMap.newKeySet();

    /** 이 turn 이 받은 질문 카드의 답이다. 카드의 답이 아니면 비어 있다. 대화 줄을 잠근 채 적어, 대기 줄에 넣는 쪽이 저장 전의 답도 본다. */
    volatile CardAnswer cardAnswer;

    /** 대기 글 turn 이 대화 자리를 잡은 시각이다. 응답 시간의 앞 turn 대기가 여기서 끝난다. 다른 turn 은 비어 있다. */
    volatile Instant openedAt;

    /** 이 turn 이 쥔 사용자 자리. 잠금을 풀 때 돌려준다. 여는 스레드와 닫는 스레드가 달라 {@code volatile} 이다. */
    @Getter(AccessLevel.NONE)
    volatile TurnSlot slot;


    TurnHandle(Long userId, Long conversationId) {
        this.userId = userId;
        this.conversationId = conversationId;
    }


    public Long userId() {
        return userId;
    }


    public CardAnswer cardAnswer() {
        return cardAnswer;
    }


    public AtomicBoolean cancelled() {
        return cancelled;
    }


    public Instant openedAt() {
        return openedAt;
    }


    /** 대기 글 turn 을 연 쪽이 자리를 잡은 직후 적는다. */
    public void markOpenedAt(Instant at) {
        openedAt = at;
    }


    /** 이 turn 이 끼운 글 받기를 닫았다. 정리했거나 run 을 하나 더 열었다. */
    public boolean steerSettled() {
        return steerClosed;
    }
}
