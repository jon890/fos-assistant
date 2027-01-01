package com.bifos.assistant.task.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.BRIEFING;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.application.port.ResumeRecords;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskReportView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.dto.PaymentFollowUpReadiness;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * [이어 하기] 로 보낸 글의 turn 입력에 넣는 「멈춘 일 기록」 구역이다(docs/features/proactive/resume-yesterday/design.md 의 「다시 시키기(PR2)」). 브리핑 답
 * 항목과 할 일 보드 대기 카드의 참조를 종류로 나눠 같은 본문을 만든다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」).
 *
 * <p>기록은 보낼 때 만든다. 모델이 쓴 값(브리핑 항목 이름과 메모, 카드 이름표, 답 글)과 사람이 쓴 질문은 모두 바깥 자료로 감싸고({@link ExternalData}),
 * 머리말과 지시 한 줄만 감싸지 않는다. 멈춘 자리 글이 사이트 이름을 읽느라 CDP 를 부를 수 있어 트랜잭션 밖에서 부른다. 기록을 만들지 못해도 turn 은 막지
 * 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BriefingResumeRecords implements ResumeRecords {

    /** 감싸기 전 기록 본문의 상한(글자)이다. 넘치면 뒤를 자른다. */
    static final int LIMIT = 6000;
    static final String HEADER = "[멈춘 일 기록]";
    static final String INSTRUCTION = "이 일을 어디까지 했는지 위 기록으로 알고 그다음부터 한다. 이미 한 조회는 되풀이하지 않는다. "
        + "로그인이나 승인, 사용자가 고를 것이 다시 필요하면 지금처럼 카드를 띄운다.";
    static final String WEB_HEADER = "[브리핑의 웹 서비스 다시 읽기]";
    /** 누르지 않을 단추의 기준은 아침 브리핑과 같은 글을 쓴다. */
    static final String WEB_INSTRUCTION = "먼저 browser_login_needed 를 위 주소와 함께 불러 로그인한다. 로그인되면 위 「읽을 것」 대로 읽어 보통 답으로 알린다. "
        + "읽기만 하고 이 사이트 밖으로 가지 않는다. %s 브라우저는 기본 비서가 직접 쓰고 다른 에이전트에게 맡기지 않는다.";
    static final String FOLLOW_UP_HEADER = "[할 일에서 시작한 일]";
    /** 예약까지가 그 할 일의 끝이다. 예약한 일을 할 일로도 남기면 같은 일을 두 번 챙긴다. */
    private static final String SCHEDULED = " 정한 때에 할 일이라 예약 작업을 만드는 것으로 마쳤어도 그 할 일을 끝내고, 답에 언제 할지 적는다.";
    static final String FOLLOW_UP_INSTRUCTION = "사용자가 위 할 일이나 제안의 「지금 하기」 를 눌러 보낸 메시지다. 이 메시지가 부탁한 일을 모두 마쳤으면 답을 쓰기 전에 follow_up_done 의 follow_up 에 위 key 를 그대로 주어 "
        + "그 할 일을 끝낸다. 로그인이나 승인, 사용자의 선택이 남았거나 일을 마치지 못했으면 부르지 않고, 뒤에 이어서 마친 때 부른다." + SCHEDULED;
    /** 답이 도는 중에 시작한 할 일은 다른 글과 한 메시지로 합쳐진다. 마친 할 일만 끝내게 글마다 key 를 짝지어 준다. */
    static final String FOLLOW_UPS_INSTRUCTION = "여러 글이 한 메시지로 합쳐졌다. 위 줄마다 할 일의 key 와 사용자가 그 할 일이나 제안의 「지금 하기」 를 눌러 보낸 글을 적었다. 글마다 따로 부탁한 일이다. "
        + "어느 글이 부탁한 일을 모두 마쳤으면 답을 쓰기 전에 follow_up_done 의 follow_up 에 그 글과 같은 줄의 key 를 그대로 주어 그 할 일만 끝낸다. 여럿을 마쳤으면 할 일마다 부른다. "
        + "로그인이나 승인, 사용자의 선택이 남았거나 마치지 못한 글의 할 일에는 부르지 않고, 뒤에 이어서 마친 때 부른다." + SCHEDULED;
    /** 「다르게 하기」 로 보낸 글의 뜻이다. 할 일의 글은 비서가 썼을 수 있고 방향은 사용자가 직접 쓴 말이다. */
    static final String DIRECTION_INSTRUCTION = "「사용자가 적은 방향」 은 사용자가 그 할 일의 「다르게 하기」 에 직접 적은 말이다. 같은 key 의 두 글은 한 부탁이고, 할 일의 글과 다르면 사용자가 적은 방향을 따른다. "
        + "미루거나 제목, 기한만 바꾸라는 말이면 일을 시작하지 않고 follow_up_done 에 그 key 와 새 title 이나 due_at 을 주어 고친 뒤, 끝내지 않고 답에 바꾼 것을 적는다. "
        + "결제 할 일은 follow_up_done 으로 끝내지 않는다. 결제했는지는 서버가 주문 내역으로 확인한다.";
    /** 결제 할 일에서 온 글에 붙이는 서버가 아는 사실이다. 앞에 그 할 일의 key 를 적는다. 방향 말풍선만 취소하고 고쳐 다시 보내면 방향이 보통 글로 오므로, 방향이 없어도 붙인다. */
    static final String PAYMENT_DIRECTION = " 는 결제 할 일이고, 이 결제는 이미 됐을 수 있다. 이 결제 할 일은 follow_up_done 으로 끝내지 않는다. 결제했는지는 서버가 주문 내역으로 확인한다. "
        + "사용자가 적은 방향이 다시 사거나 결제 방법을 바꾸라는 말이면 이 줄이 앞선다. 새로 맡기거나 선택, 승인 카드를 열지 않는다. ";
    /** 시작 글이 든 메시지를 찾을 때 거슬러 보는 사용자 메시지 수다. 이번 질문은 구역을 만들기 전에 저장돼 맨 앞에 있고, 다시 시도한 질문도 가까이 있다. */
    private static final int START_SCAN = 20;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final String ASK = "ask:";
    private static final int NAME_LIMIT = 30;
    /** 탭 카드의 멈춤을 다시 볼 때 읽는 앞 폭이다. 탭의 7일 창에 대기 줄에서 기다린 때와 판정 줄의 앞당김 폭을 더한다. */
    private static final Duration CATALOG_SCAN = Duration.ofDays(15);
    /** 열쇠가 멈춘 때보다 앞당겨 보는 여유다. 브리핑 모으기의 기록 여유와 같다. */
    private static final Duration STOP_MARGIN = Duration.ofDays(1);

    private final BriefingResumeJudge judge;
    private final BriefingStops stops;
    private final ProactiveCheckRepository checks;
    private final ChatMessageRepository messages;
    private final StoppedWorkReads works;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final BriefingWebReads webReads;
    private final WatchResume watches;
    private final UnattendedOrigins origins;
    private final InstructionSets instructions;
    private final FollowUpAgentRequests followUpRequests;


    @Override
    public String sectionOf(CurrentUser user, Long conversationId, List<ResumeRef> refs) {
        StringBuilder body = new StringBuilder();
        StringBuilder web = new StringBuilder();
        List<ResumeRef> followUps = refs.stream().filter(ref -> ref.followUp() != null).toList();
        for (ResumeRef ref : refs) {
            if (ref.followUp() != null) {
                // 할 일의 시작 글은 멈춘 일이 아니라 기록이 없다. 마친 뒤 끝낼 할 일은 아래에서 한 구역으로 알린다(card-statement 설계 「할 일에서 시작하기」)
                continue;
            }
            try {
                if (ref.watch()) {
                    web.append(watches.section(user, conversationId, ref));
                    continue;
                }
                Optional<ResumeItems.Item> webItem = ref.briefing() ? briefingItem(user, conversationId, ref).filter(item -> item.web() != null)
                    : Optional.empty();
                if (webItem.isPresent()) {
                    webRecord(user, webItem.get()).ifPresent(web::append);
                    continue;
                }
                record(user, conversationId, ref).ifPresent(text -> body.append(body.isEmpty() ? "" : "\n\n").append(text));
            } catch (RuntimeException ex) {
                log.warn("멈춘 일 기록을 만들지 못했다 messageId={} kind={}", ref.messageId(), ex.getClass().getSimpleName());
                if (ref.watch()) {
                    // 부탁 없이 「이어서 해 줘」 만 받은 모델이 할 일을 짐작하지 않게 한다
                    web.append(WatchResume.ASK_AGAIN_SECTION);
                }
            }
        }
        if (!followUps.isEmpty()) {
            web.append(followUpSection(user, conversationId, followUps));
        }
        if (body.isEmpty()) {
            return web.toString();
        }
        String text = body.length() > LIMIT ? body.substring(0, LIMIT) + "\n(뒤를 잘랐다)" : body.toString();
        return HEADER + "\n" + ExternalData.wrap(text) + "\n" + INSTRUCTION + "\n\n" + web;
    }


    /** 할 일에서 시작한 글의 구역이다. 다른 글과 합쳐졌으면 할 일마다 자기 글을 함께 적는다. */
    private String followUpSection(CurrentUser user, Long conversationId, List<ResumeRef> followUps) {
        Map<ResumeRef, String> texts = mergedTexts(conversationId, followUps);
        StringBuilder text = new StringBuilder(FOLLOW_UP_HEADER).append('\n');
        for (ResumeRef ref : followUps) {
            text.append("follow-up:").append(ref.followUp());
            if (texts.containsKey(ref)) {
                // 글의 줄바꿈이 다른 할 일의 줄처럼 보이지 않게 JSON 글로 한 줄에 적는다
                text.append(ref.writtenByUser() ? " 사용자가 적은 방향: " : " 보낸 글: ").append(JSON.writeValueAsString(texts.get(ref)));
            }
            text.append('\n');
        }
        text.append(texts.isEmpty() ? FOLLOW_UP_INSTRUCTION : FOLLOW_UPS_INSTRUCTION);
        if (followUps.stream().anyMatch(ResumeRef::writtenByUser)) {
            text.append('\n').append(DIRECTION_INSTRUCTION);
        }
        followUps.stream().map(ResumeRef::followUp).distinct().forEach(id -> followUpRequests.paymentReadiness(user, UUID.fromString(id))
            .ifPresent(readiness -> text.append("\nfollow-up:").append(id).append(PAYMENT_DIRECTION).append(paymentDirection(readiness))));
        return text.append("\n\n").toString();
    }


    /** 서버가 지금 읽은 상태에 맞는 다음 행동만 안내한다. 결제가 됐는지를 이 상태로 판단하지 않는다. */
    private static String paymentDirection(PaymentFollowUpReadiness readiness) {
        return switch (readiness.state()) {
            case READY -> "할 일의 「지금 하기」 를 눌러 주문 내역부터 확인하라고 안내한다.";
            case WORK_ENDED -> "맡긴 일이 끝나 이어 갈 수 없다. 주문 내역을 직접 확인한 뒤 할 일을 닫으려면 「하지 않기」 를 누르라고 안내한다.";
            case WORK_WAITING -> "맡긴 일이 다른 확인을 기다린다. 대화에 남은 카드나 질문이 있으면 먼저 마치고, 없으면 잠시 뒤 다시 확인하라고 안내한다.";
            case null -> "이어 갈 수 있는지 확인하지 못했다. 누를 수 있는 버튼을 단정하지 않고 할 일의 상태와 주문 내역을 직접 확인하라고 안내한다.";
        };
    }


    /** 합쳐진 메시지에서 할 일마다 자기 글을 찾는다. 합쳐지지 않았거나 하나라도 찾지 못하면 비어 있어 key 만 알린다. */
    private Map<ResumeRef, String> mergedTexts(Long conversationId, List<ResumeRef> followUps) {
        try {
            ChatMessage sent = messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.USER, PageRequest.of(0, START_SCAN)).stream()
                .filter(message -> message.sentParts() != null && message.sentParts().resumes().containsAll(followUps))
                .findFirst()
                .orElse(null);
            if (sent == null) {
                return Map.of();
            }
            Map<ResumeRef, String> texts = new HashMap<>();
            followUps.forEach(ref -> sent.sentParts().mergedTextOf(ref, sent.content()).ifPresent(text -> texts.put(ref, text)));
            return texts.keySet().containsAll(followUps) ? texts : Map.of();
        } catch (RuntimeException ex) {
            log.warn("합친 시작 글을 나누지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    @Override
    public List<String> requestOf(Long userId, Long conversationId, ResumeRef ref) {
        return ref.watch() ? watches.requestOf(userId, conversationId, ref) : List.of();
    }


    /**
     * 로그인 줄에서 다시 읽는 것은 언제나 보기만 한다(briefing-personalization 스펙 DECISION34). 멈춘 일은 멈춘 자리를 낸 실행 가운데 하나라도 보기만 하는 실행이면 보기만 한다.
     */
    @Override
    public boolean viewOnly(CurrentUser user, Long conversationId, ResumeRef ref) {
        if (ref.followUp() != null || ref.watch()) {
            return false;
        }
        try {
            List<String> stopped = ref.catalog() != null ? ref.catalog().stops()
                : briefingItem(user, conversationId, ref).filter(item -> item.web() == null).map(ResumeItems.Item::stops).orElse(List.of());
            return stopped.isEmpty() || !stopped.stream().allMatch(key -> origins.writable(user.id(), stoppedExecution(user, key)));
        } catch (RuntimeException ex) {
            log.warn("이어 하는 일을 처음 연 실행을 찾지 못했다 messageId={} kind={}", ref.messageId(), ex.getClass().getSimpleName());
            return true;
        }
    }


    /** 그 멈춤을 낸 실행의 번호다. 승인과 넘기기는 그 줄을 만든 실행, 선택 카드는 그 답의 실행, 질문은 물은 실행이다. 모르면 null 이다. */
    private Long stoppedExecution(CurrentUser user, String key) {
        if (key.startsWith(BriefingResumeJudge.ACTION)) {
            return works.states(user.id(), BriefingResumeJudge.actionIds(List.of(key))).stream().findFirst()
                .map(StopActionState::originExecutionId).orElse(null);
        }
        if (key.startsWith(ASK)) {
            return messages.findById(Long.valueOf(key.substring(ASK.length()))).map(ChatMessage::executionId).orElse(null);
        }
        return key.startsWith(BriefingResumeJudge.QUESTION) ? Long.valueOf(key.substring(BriefingResumeJudge.QUESTION.length())) : null;
    }


    @Override
    public void started(CurrentUser user, Long conversationId, List<ResumeRef> refs, Long rootExecutionId) {
        for (ResumeRef ref : refs) {
            try {
                if (ref.briefing() && briefingItem(user, conversationId, ref).filter(item -> item.web() != null).isPresent()) {
                    judge.checkIdOf(user.id(), ref.messageId()).ifPresentOrElse(
                        checkId -> webReads.started(checkId, ref.itemId(), rootExecutionId), () -> webReads.unrecorded(rootExecutionId));
                }
            } catch (RuntimeException ex) {
                // 웹 항목인지조차 알 수 없다. 범위 없이 돌지 않게 이 실행의 브라우저 도구를 막는다
                log.warn("웹 서비스 읽기 turn 의 실행을 적지 못했다 messageId={} kind={}", ref.messageId(), ex.getClass().getSimpleName());
                webReads.unrecorded(rootExecutionId);
            }
        }
    }


    /**
     * 브리핑의 로그인 줄에서 온 글의 구역이다(briefing-personalization 설계 「로그인 줄과 이어 하기」). 이름, 주소, 읽을 것, 전체 지침은 사용자가 쓴 값이라 바깥
     * 자료로 감싸고 지시만 감싸지 않는다. 그사이 지웠거나 끈 서비스면 비어 있다.
     */
    private Optional<String> webRecord(CurrentUser user, ResumeItems.Item item) {
        return webReads.service(user.id(), item.web()).filter(BriefingWebService::enabled).map(service -> {
            StringBuilder text = new StringBuilder("이름: ").append(service.name()).append('\n')
                .append("주소: ").append(service.url()).append('\n')
                .append("읽을 것: ").append(service.read()).append('\n');
            String guide = webReads.userGuide(user.id());
            if (guide != null) {
                text.append("사용자의 브리핑 지침:\n").append(guide).append('\n');
            }
            return WEB_HEADER + "\n" + ExternalData.wrap(text.toString().strip()) + "\n" + WEB_INSTRUCTION.formatted(instructions.current().part(BRIEFING, "web.press")) + "\n\n";
        });
    }


    /** 그 대화에 있는 그 사용자의 브리핑 답 항목이다. 브리핑 답이 아니거나 항목이 없으면 비어 있다. */
    private Optional<ResumeItems.Item> briefingItem(CurrentUser user, Long conversationId, ResumeRef ref) {
        return messages.findById(ref.messageId())
            .filter(message -> conversationId.equals(message.conversationId()) && message.role() == MessageRole.ASSISTANT)
            .flatMap(answer -> judge.checkIdOf(user.id(), answer.id()))
            .flatMap(checks::findById)
            .map(ProactiveCheck::resumeItems)
            .flatMap(items -> items.item(ref.itemId()));
    }


    private Optional<String> record(CurrentUser user, Long conversationId, ResumeRef ref) {
        return ref.briefing() ? briefingRecord(user, conversationId, ref) : catalogRecord(user, ref.catalog());
    }


    /**
     * 할 일 보드 대기 카드의 기록이다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」). 참조에는 열쇠만 있어 멈춤을 다시 보아 대화와 일, 멈춘 때를
     * 찾는다. 브리핑 항목 이름과 메모 자리에는 일 이름 후보를 넣는다. 멈춤을 하나도 다시 찾지 못하면 비어 있다.
     */
    private Optional<String> catalogRecord(CurrentUser user, ResumeRef.Catalog catalog) {
        Instant from = clock.instant().minus(CATALOG_SCAN);
        // 기간과 상관없이 다시 시킨 일(보드 대기 카드)은 고정 폭보다 오래 멈췄을 수 있다. 대표 열쇠가 멈춘 때에서 하루 앞부터 본다(task-catalog 설계 PR7 5번).
        Instant stopped = stops.stoppedAt(user, catalog.lead()).map(at -> at.minus(STOP_MARGIN)).orElse(from);
        Map<String, Revisit> revisits = stops.revisit(user, catalog.stops(), stopped.isBefore(from) ? stopped : from, null);
        Revisit lead = Optional.ofNullable(revisits.get(catalog.lead())).filter(revisit -> revisit.at() != null)
            .or(() -> catalog.stops().stream().map(revisits::get).filter(revisit -> revisit != null && revisit.at() != null).findFirst())
            .orElse(null);
        if (lead == null) {
            return Optional.empty();
        }
        ResumeItems.Item item = new ResumeItems.Item(catalog.lead(), catalog.stops(), lead.key(), lead.conversationId(), lead.work(), lead.at(),
            null, List.of());
        StringBuilder text = new StringBuilder();
        Optional<TaskCardView> card = cardOf(user, item);
        card.map(view -> view.workTitle() != null ? view.workTitle() : view.title())
            .filter(name -> !name.isBlank())
            .or(() -> question(user, item).map(question -> BriefingStopTypes.firstLine(question, NAME_LIMIT)))
            .ifPresent(name -> text.append("일: ").append(name).append('\n'));
        return Optional.of(body(user, item, card, text));
    }


    /** 그 대화에 있는 그 사용자의 브리핑 답 항목 하나의 기록이다. 브리핑 답이 아니거나 항목이 없으면 비어 있다. */
    private Optional<String> briefingRecord(CurrentUser user, Long conversationId, ResumeRef ref) {
        ChatMessage answer = messages.findById(ref.messageId())
            .filter(message -> conversationId.equals(message.conversationId()) && message.role() == MessageRole.ASSISTANT)
            .orElse(null);
        if (answer == null) {
            return Optional.empty();
        }
        ResumeItems.Item item = judge.checkIdOf(user.id(), answer.id())
            .flatMap(checks::findById)
            .map(ProactiveCheck::resumeItems)
            .flatMap(items -> items.item(ref.itemId()))
            .orElse(null);
        if (item == null) {
            return Optional.empty();
        }
        StringBuilder text = new StringBuilder();
        briefingLine(answer.content(), ref.itemId()).ifPresent(line -> {
            text.append("일: ").append(line.label()).append('\n');
            if (line.note() != null) {
                text.append("브리핑 메모: ").append(line.note()).append('\n');
            }
        });
        return Optional.of(body(user, item, cardOf(user, item), text));
    }


    /** 두 종류가 함께 쓰는 기록 본문이다. 멈춘 때, 사람의 질문, 멈춘 자리, 카드 진행, 멈춘 선택 카드가 든 답이다. */
    private String body(CurrentUser user, ResumeItems.Item item, Optional<TaskCardView> card, StringBuilder text) {
        text.append("멈춘 때: ").append(WHEN.format(item.stoppedAt().atZone(serviceTime.zone()))).append('\n');
        question(user, item).ifPresent(question -> text.append("이 일을 시작한 사용자의 질문:\n").append(question).append('\n'));
        for (String key : item.stops()) {
            if (key.startsWith(BriefingResumeJudge.ACTION)) {
                works.place(UUID.fromString(key.substring(BriefingResumeJudge.ACTION.length())))
                    .filter(place -> !place.isBlank())
                    .ifPresent(place -> text.append("멈춘 자리: ").append(place).append('\n'));
            }
        }
        card.map(BriefingResumeRecords::cardText).ifPresent(text::append);
        for (String key : item.stops()) {
            if (key.startsWith(ASK)) {
                messages.findById(Long.valueOf(key.substring(ASK.length())))
                    .ifPresent(message -> text.append("멈춘 선택 카드가 든 답:\n").append(message.content()).append('\n'));
            }
        }
        return text.toString().strip();
    }


    /** 브리핑 답 결과 블록에서 그 항목의 줄이다. */
    private static Optional<AnswerBlocks.ResultItem> briefingLine(String content, String itemId) {
        return AnswerBlocks.blocks(content).stream()
            .filter(block -> block.kind() == AnswerBlocks.Kind.RESULT)
            .flatMap(block -> block.result().items().stream())
            .filter(line -> itemId.equals(line.attributes().get("resume")))
            .findFirst();
    }


    /** 그 일을 시작한 사람의 질문 전문이다. 대표 멈춤부터 질문이 있는 첫 멈춤의 것이다. */
    private Optional<String> question(CurrentUser user, ResumeItems.Item item) {
        Map<String, Revisit> revisits = stops.revisit(user, item.stops(), item.stoppedAt().minus(BriefingResumeJudge.SCAN_MARGIN),
            item.conversationId());
        return item.stops().stream()
            .sorted((left, right) -> Boolean.compare(!left.equals(item.lead()), !right.equals(item.lead())))
            .map(revisits::get)
            .filter(revisit -> revisit != null && revisit.questionMessageId() != null)
            .findFirst()
            .flatMap(revisit -> messages.findById(revisit.questionMessageId()))
            .map(ChatMessage::content)
            .filter(content -> !content.isBlank());
    }


    /** 그 일의 맡긴 일 카드나 일 카드다. */
    private Optional<TaskCardView> cardOf(CurrentUser user, ResumeItems.Item item) {
        if (item.work() == null || item.conversationId() == null) {
            return Optional.empty();
        }
        return works.bundles(user, item.conversationId()).stream()
            .map(TaskCardBundle::view)
            .filter(view -> item.work().equals(workKey(view)))
            .findFirst();
    }


    /** 카드의 진행이다. 하위 작업의 가린 칸은 넣지 않는다. */
    private static String cardText(TaskCardView view) {
        StringBuilder text = new StringBuilder("카드 상태: ").append(view.state()).append('\n');
        String title = view.workTitle() != null ? view.workTitle() : view.title();
        if (title != null && !title.isBlank()) {
            text.append("카드 이름: ").append(title).append('\n');
        }
        if (view.progress() != null && view.progress().text() != null) {
            text.append("마지막 진행: ").append(view.progress().text()).append('\n');
        }
        for (SubtaskLineView line : view.subtasks()) {
            text.append("- 하위 작업 ").append(Objects.requireNonNullElse(line.name(), "(이름 없음)")).append(": ").append(line.state());
            SubtaskReportView report = line.report();
            if (report != null && report.summary() != null) {
                text.append(". 보고: ").append(report.summary());
            }
            if (report != null) {
                report.fields().stream().filter(field -> !field.sensitive()).forEach(field -> text.append(". ").append(field.name())
                    .append(" ").append(Objects.requireNonNullElse(field.before(), "")).append(" → ")
                    .append(Objects.requireNonNullElse(field.after(), "")).append("(").append(field.state()).append(")"));
            }
            text.append('\n');
        }
        return text.toString();
    }


    /** 카드의 일 열쇠다. {@code BriefingStops} 가 짚을 때 적은 열쇠와 같은 규칙이다. */
    private static String workKey(TaskCardView view) {
        return view.answerExecutionId() != null ? "answer:" + view.answerExecutionId()
            : view.taskId() != null ? "task:" + view.taskId() : "work:" + view.workId();
    }
}
