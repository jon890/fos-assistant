package com.bifos.assistant.quality.application;

import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.user.application.SignInPolicy;
import com.bifos.assistant.quality.application.dto.DeployCheckView;
import com.bifos.assistant.quality.application.dto.OpenedDeployCheck;
import com.bifos.assistant.quality.application.dto.StartedDeployCheck;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.CheckReason;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 배포 뒤 확인 한 줄({@code eval_run})의 쓰기를 맡는다. 쓰기마다 평가 DB 의 짧은 트랜잭션 하나다. 알림은 비서 DB 에 있어 줄을 끝내기 전에 따로 적는다.
 *
 * <p>실행기는 Hermes 를 기다리는 동안 트랜잭션을 쥐지 않는다. 기능이 끝날 때마다 {@link #record} 로 결과를 더해, 도중에 서버가 다시
 * 떠도 실패한 기능의 대화 번호가 남는다(docs/features/admin/agent-quality/design.md 의 「실행기 구현 메모」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeployCheckRuns {

    static final String FAILED_TITLE = "배포 뒤 확인이 실패했어요";

    /** 모델이나 그림 서비스를 쓰지 못해 기능을 확인하지 못한 까닭이다. */
    private static final Set<String> MODEL_ACCESS = Stream.of(CheckReason.MODEL_CREDENTIAL_MISSING, CheckReason.MODEL_CREDENTIAL_REJECTED,
        CheckReason.MODEL_QUOTA_EXHAUSTED, CheckReason.MODEL_UNAVAILABLE, CheckReason.IMAGE_QUOTA_EXHAUSTED)
        .map(Enum::name)
        .collect(Collectors.toUnmodifiableSet());

    private final EvalRunStore runs;
    private final QualityRunSlot slot;
    private final TransactionTemplate transactions;
    private final AppUserRepository users;
    private final NotificationService notifications;
    private final SignInPolicy signInPolicy;
    private final Clock clock;


    /**
     * 도는 확인이 없으면 새 줄을 만든다. 공통 시작 잠금 안에서 찾으므로 두 요청이 겹쳐도 하나만 만든다. 실행 슬롯은 쥐지 않는다.
     *
     * @param evaluationUserId 평가 전용 사용자. 그룹마다 하나다
     * @return 만든 줄이나 이미 도는 줄과, 만들었는지
     * @throws ApiException {@code EVALUATION_USER_MISSING}. 평가 사용자 행이 없다
     */
    public OpenedDeployCheck open(Long evaluationUserId, QualityRunTrigger trigger) {
        AppUser evaluation = users.findById(evaluationUserId)
            .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "the evaluation user is missing"));
        return slot.underLock(() -> runs.findRunning(evaluation.groupId(), QualityRunKind.DEPLOY_CHECK)
            .map(running -> opened(running, false))
            .orElseGet(() -> opened(runs.save(QualityRun.start(evaluation.groupId(), QualityRunKind.DEPLOY_CHECK, trigger, clock.instant())), true)));
    }


    private static OpenedDeployCheck opened(QualityRun run, boolean created) {
        return new OpenedDeployCheck(run.id(), new StartedDeployCheck(DeployCheckView.of(run), created));
    }


    /** 확인의 공개 번호다. 확인이 쓰는 대화마다 비울 것의 주인으로 적는다. */
    UUID ownerOf(Long runId) {
        return runs.findById(runId).orElseThrow().publicId();
    }


    /** 기능 하나의 결과를 더한다. */
    public void record(Long runId, FeatureResult result, int modelCalls) {
        slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            run.record(result, modelCalls);
            return runs.save(run);
        });
    }


    /** 보관 기간이 지나 대화를 지운 기능의 대화·실행 링크를 비운다. 지우지 못한 대화의 링크는 남긴다. */
    public void dropLinks(Long runId, Set<UUID> removed) {
        slot.underLock(() -> runs.findById(runId).map(run -> {
            run.dropLinks(removed);
            return runs.save(run);
        }));
    }


    /**
     * 확인을 끝낸다. 실패한 기능이 있거나 통과한 기능이 하나도 없으면 {@code FAILED} 이고 그룹의 관리자마다 알림을 남긴다. 알림을 먼저
     * 적고, 공통 시작 잠금 안에서 줄을 다시 읽어 닫는다. 그 사이에 멈추면 줄이 도는 중으로 남아 다음 기동이 다시 끝내고, 이미 적은 알림은 겹쳐 적지 않는다.
     *
     * <p>다음 확인이 통과해도 앞 실패 알림을 읽음으로 바꾸지 않는다. 실패 기록은 사람이 보고 지운다.
     */
    public QualityRun finish(Long runId) {
        QualityRun run = runs.findById(runId).orElseThrow();
        if (!run.running()) {
            return run;
        }
        if (!passed(run)) {
            notifyAdmins(run, failedOf(run));
        }
        return slot.underLock(() -> {
            QualityRun current = runs.findById(runId).orElseThrow();
            if (!current.running()) {
                return current;
            }
            current.finish(passed(current) ? QualityRunStatus.PASSED : QualityRunStatus.FAILED, clock.instant());
            return runs.save(current);
        });
    }


    private static boolean passed(QualityRun run) {
        return failedOf(run).isEmpty() && run.results().stream().anyMatch(result -> result.status() == FeatureStatus.PASSED);
    }


    private static List<FeatureResult> failedOf(QualityRun run) {
        return run.results().stream().filter(result -> result.status().failed()).toList();
    }


    /**
     * 서버가 다시 뜨거나 평가 DB 를 잃어 끊긴 확인을 끝낸다. 끝내지 못한 기능은 {@code INTERRUPTED} 로 적고 다시 돌리지 않는다(이 기능 설계 DECISION7).
     *
     * <p>배포 자체가 재기동이라 다시 돌리면 같은 배포의 확인이 겹친다. 파이프라인은 실패로 보고 사람이 「다시 확인」 한다.
     */
    public void interruptRunning() {
        for (QualityRun run : runs.findRunning(QualityRunKind.DEPLOY_CHECK)) {
            recordInterrupted(run);
            notifyAdmins(run, failedOf(run));
            slot.underLock(() -> {
                QualityRun current = runs.findById(run.id()).orElseThrow();
                if (!current.running()) {
                    return current;
                }
                recordInterrupted(current);
                current.finish(QualityRunStatus.FAILED, clock.instant());
                return runs.save(current);
            });
            log.warn("서버가 다시 떠 끊긴 배포 뒤 확인을 실패로 끝냈다 runId={}", run.id());
        }
    }


    private static void recordInterrupted(QualityRun run) {
        Set<QualityFeature> done = run.results().stream().map(FeatureResult::feature).collect(Collectors.toSet());
        EnumSet<QualityFeature> left = EnumSet.allOf(QualityFeature.class);
        left.removeAll(done);
        for (QualityFeature feature : left) {
            run.record(new FeatureResult(feature, FeatureStatus.FAILED, CheckReason.INTERRUPTED.name(), 0, null, List.of()), 0);
        }
    }


    /** 본문은 실패한 기능 이름만 담는다. 모델이 쓴 글과 대화 내용은 넣지 않는다. */
    private void notifyAdmins(QualityRun run, List<FeatureResult> failed) {
        NoticeBody body = failed.isEmpty() ? NoticeBody.sentence("확인한 기능이 없어요.", "확인한 기능이 없어.") : failedBody(failed);
        NotificationTarget target = new NotificationTarget(NotificationTargetType.ADMIN_QUALITY, null);
        transactions.executeWithoutResult(status -> {
            for (AppUser admin : users.findByGroupIdAndRole(run.groupId(), UserRole.ADMIN)) {
                if (signInPolicy.revoked(admin.email())) {
                    continue;
                }
                notifications.notifyOnce(admin.id(), NotificationKind.QUALITY_CHECK_FAILED, FAILED_TITLE, body, target, run.publicId());
            }
        });
    }


    /**
     * 실패한 기능을 규칙 미달, 모델을 쓰지 못한 것, 환경 오류로 나눠 적는다. 환경 오류는 평가 비서의 Control Plane 연결이 없었다는 사실만 말하고 품질 문제가 아니라고 단정하지 않는다.
     * 배포가 {@code /mcp} 인증을 깬 회귀도 같은 모습이기 때문이다.
     */
    static NoticeBody failedBody(List<FeatureResult> failed) {
        List<FeatureResult> blocked = failed.stream().filter(DeployCheckRuns::modelAccess).toList();
        Map<Boolean, List<FeatureResult>> split = failed.stream()
            .filter(result -> !modelAccess(result))
            .collect(Collectors.partitioningBy(result -> CheckReason.ENVIRONMENT.name().equals(result.reasonCode())));
        List<String> polite = new ArrayList<>();
        List<String> casual = new ArrayList<>();
        if (!split.get(false).isEmpty()) {
            polite.add(labels(split.get(false)) + " 확인이 통과하지 못했어요.");
            casual.add(labels(split.get(false)) + " 확인이 통과하지 못했어.");
        }
        if (!blocked.isEmpty()) {
            polite.add(labels(blocked) + " 기능은 모델의 한도나 토큰, 연결 문제로 확인하지 못했어요.");
            casual.add(labels(blocked) + " 기능은 모델의 한도나 토큰, 연결 문제로 확인하지 못했어.");
        }
        if (!split.get(true).isEmpty()) {
            String environment = labels(split.get(true)) + " 확인은 평가 비서의 Control Plane 연결이 없었";
            polite.add(environment + "어요. 연결 문제(배포 직후라면 Control Plane 회귀일 수 있음)부터 보세요.");
            casual.add(environment + "어. 연결 문제(배포 직후라면 Control Plane 회귀일 수 있음)부터 봐.");
        }
        return NoticeBody.sentence(String.join(" ", polite), String.join(" ", casual));
    }


    private static boolean modelAccess(FeatureResult result) {
        return result.reasonCode() != null && MODEL_ACCESS.contains(result.reasonCode());
    }


    private static String labels(List<FeatureResult> results) {
        return results.stream().map(result -> featureLabel(result.feature())).collect(Collectors.joining(", "));
    }


    /** 알림 본문에 쓰는 기능 이름이다. 화면의 이름과 같다. */
    static String featureLabel(QualityFeature feature) {
        return switch (feature) {
            case SEARCH -> "검색과 출처";
            case DELEGATION -> "위임";
            case FILE_PUT -> "내 파일 넣기";
            case IMAGE -> "그림 만들기";
            case MEMORY_READ -> "기억 읽기";
            case TASK_FIRE -> "예약 작업 발화";
            case PHOTO_INSPECT -> "원본 사진 조회";
            case TOOL_DISCOVERY -> "도구 찾기";
        };
    }
}
