package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.port.CheckReportErasure;
import com.bifos.assistant.chat.turn.application.port.CheckReportReads;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.domain.CheckNews;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.CheckReportJsonConverter;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;

/**
 * 살펴보기 보고를 봉인해 적고, 풀어 읽고, 사용자가 대화를 읽으면 연 것으로 적고, 대화를 지울 때 지운다.
 *
 * <p>보고의 알린 사실에는 메일에서 읽은 글이 들 수 있어 사용자 데이터 key 로 봉인한다(ADR-20261008 / data-encryption). KEK 가 없는 설치는
 * 평문이다. 보고 본문은 로그에 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckReports implements CheckReportErasure, CheckReportReads {

    private final ProactiveCheckRepository checks;
    private final ConversationRepository conversations;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 이미 저장한 살펴보기 줄에 보고를 적는다. {@code report} 가 null 이면 아무것도 하지 않는다.
     *
     * <p>살펴보기가 도는 동안 사용자가 그 대화를 지웠으면 적지 않는다. 대화 줄을 공유 잠금으로 읽어 삭제와 차례를 맞춘다. 봉인하거나 적지 못해도 던지지
     * 않는다. 던지면 살펴보기 줄이 도는 상태로 남는다. 봉인하지 못한 보고를 평문으로 적지 않는다.
     */
    public void record(ProactiveCheck check, CheckReport report) {
        if (report == null) {
            return;
        }
        store(check, report, stored -> checks.recordReport(check.id(), stored.content(), stored.keyId()));
    }


    /**
     * 알리지 않고 아침 브리핑에 넘기는 살펴보기의 보고에 브리핑이 읽을 글을 더한다. 플러그인 도구만 실패한 실행처럼 보고가 없던 실행은 이 글만 담은 보고를 만들고 연 것으로 적는다. 열지 않은
     * 것으로 두면 다음 매일 깨우기가 막힌다. 적었던 보고를 풀지 못하면 덮지 않는다.
     */
    void recordNews(ProactiveCheck check, CheckNews news) {
        ProactiveCheck saved = news.isEmpty() ? null : checks.findById(check.id()).orElse(null);
        if (saved == null) {
            return;
        }
        if (!saved.hasReport()) {
            CheckReport onlyNews = new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of()).withNews(news);
            store(saved, onlyNews, stored -> {
                checks.recordReport(saved.id(), stored.content(), stored.keyId());
                checks.findById(saved.id()).ifPresent(each -> each.openReport(clock.instant()));
            });
            return;
        }
        of(saved).ifPresent(report -> store(saved, report.withNews(news),
            stored -> checks.replaceReport(saved.id(), stored.content(), stored.keyId())));
    }


    private void store(ProactiveCheck check, CheckReport report, Consumer<SealedText> write) {
        try {
            String plain = CheckReportJsonConverter.write(report);
            SealedText stored = cipher.seal(check.userId(), aad(check), plain).orElseGet(() -> new SealedText(plain, null));
            transactions.executeWithoutResult(status -> {
                boolean deleted = conversations.findByIdForShare(check.conversationId())
                    .filter(conversation -> conversation.deletedAt() != null)
                    .isPresent();
                if (!deleted) {
                    write.accept(stored);
                }
            });
        } catch (RuntimeException ex) {
            log.warn("살펴보기 보고를 적지 못했다 checkId={} error={}", check.id(), ex.getClass().getSimpleName());
        }
    }


    /** 그 줄에 적은 보고다. 없거나 풀지 못하거나 읽지 못하면 비어 있다. 까닭은 번호만 로그에 남긴다. */
    public Optional<CheckReport> of(ProactiveCheck check) {
        if (!check.hasReport()) {
            return Optional.empty();
        }
        Optional<String> plain = check.reportKeyId() == null
            ? Optional.of(check.reportText())
            : cipher.open(check.reportKeyId(), check.userId(), aad(check), check.reportText());
        if (plain.isEmpty()) {
            log.warn("살펴보기 보고를 풀지 못했다 checkId={}", check.id());
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(CheckReportJsonConverter.read(plain.get()));
        } catch (JacksonException ex) {
            log.warn("살펴보기 보고를 읽지 못했다 checkId={} error={}", check.id(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 점검 대화를 읽은 사용자의 그 대화 보고를 연 것으로 적는다. 다른 사용자와 다른 대화의 보고는 건드리지 않는다. */
    @Override
    @Transactional
    public void markRead(Long userId, Long conversationId, Instant now) {
        checks.findByUserIdAndConversationIdAndReportTextIsNotNullAndReportOpenedAtIsNull(userId, conversationId)
            .forEach(check -> check.openReport(now));
    }


    @Override
    @Transactional
    public void markAllRead(Long userId, Instant now) {
        checks.findByUserIdAndReportTextIsNotNullAndReportOpenedAtIsNullOrderByStartedAtDesc(userId).stream()
            .filter(check -> check.finishedAt() != null && check.finishedAt().isBefore(now))
            .forEach(check -> check.openReport(now));
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseReports(Long userId, Long conversationId) {
        checks.eraseReports(userId, conversationId);
    }


    private static String aad(ProactiveCheck check) {
        return "proactive_check:" + check.id() + ":report:user:" + check.userId();
    }
}
