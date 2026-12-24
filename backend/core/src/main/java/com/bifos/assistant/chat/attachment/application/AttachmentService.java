package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.dto.AgentInput;
import com.bifos.assistant.chat.attachment.application.dto.AgentPhoto;
import com.bifos.assistant.chat.attachment.application.dto.AttachmentContent;
import com.bifos.assistant.chat.attachment.application.dto.EmbeddedImages;
import com.bifos.assistant.chat.attachment.application.dto.ExtraImage;
import com.bifos.assistant.chat.attachment.application.dto.InspectedImage;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.attachment.domain.AttachmentDocuments;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.domain.UnsentAttachmentsGoneException;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.runtime.application.dto.RunImage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화에 올린 사진과 문서를 받고 판정하고 행을 만든다.
 *
 * <p>첨부는 대화를 통해서만 닿는다. 먼저 대화의 주인인지 보고, 첨부는 언제나 첨부 번호와 대화 번호를
 * 함께 써서 찾는다. 대화 주인만 확인하고 번호로만 찾으면 내 대화 번호에 남의 첨부 번호를 붙여 읽을 수
 * 있다. 근거는 ADR-020 에 있다.
 */
@Service
@RequiredArgsConstructor
public class AttachmentService {

    private static final int ORIGINAL_NAME_LIMIT = 255;
    private static final String FALLBACK_NAME = "image";

    private final ConversationAccess access;
    private final ChatAttachmentRepository attachments;
    private final AttachmentStore store;
    private final AttachmentProperties properties;
    private final Clock clock;
    private final AttachmentImages images;
    private final AttachmentInspection inspection;
    private final AttachmentCleaner cleaner;
    private final PlatformTransactionManager transactions;
    private final MediaPipelineEvents mediaEvents;


    /** 보낸 원본만 읽는다. 만료된 파일이 아직 정리되지 않았어도 도구에는 주지 않는다. */
    public InspectedImage inspect(CurrentUser user, Long conversationId, Long attachmentId, List<Integer> region) {
        return inspect(user, conversationId, attachmentId, region, () -> true);
    }


    /** decode 차례를 기다리는 동안에도 실행 취소를 검사한다. */
    public InspectedImage inspect(
        CurrentUser user, Long conversationId, Long attachmentId, List<Integer> region, BooleanSupplier active) {
        ChatAttachment attachment = requireInspectable(user, conversationId, attachmentId);
        InspectedImage result = "image/gif".equals(attachment.contentType()) || "image/webp".equals(attachment.contentType())
            ? inspection.readRaw(attachment)
            : inspection.read(attachment, region, active);
        requireInspectable(user, conversationId, attachmentId);
        return result;
    }


    /** 명시적으로 요청한 개요와 그림을 고칠 바탕(ADR-20261120 / image-source)은 보낸 원본을 바이트 그대로 받는다. */
    public InspectedImage inspectOverview(CurrentUser user, Long conversationId, Long attachmentId) {
        ChatAttachment attachment = requireInspectable(user, conversationId, attachmentId);
        InspectedImage result = inspection.readRaw(attachment);
        requireInspectable(user, conversationId, attachmentId);
        return result;
    }


    /** 변환 진행 중에도 원본을 읽지 않고 SQL 상태만 다시 확인한다. */
    public void validateInspection(CurrentUser user, Long conversationId, Long attachmentId) {
        requireInspectable(user, conversationId, attachmentId);
    }


    private ChatAttachment requireInspectable(CurrentUser user, Long conversationId, Long attachmentId) {
        ChatAttachment attachment = requireOwnAttachment(user, conversationId, attachmentId);
        if (!user.id().equals(attachment.uploadedByUserId()) || attachment.messageId() == null) {
            throw notAttachable();
        }
        if (!attachment.isVisible() || !attachment.expiresAt().isAfter(clock.instant())) {
            throw new ApiException(ErrorCode.ATTACHMENT_GONE, "this attachment is no longer kept");
        }
        if (!inspectable(attachment)) {
            throw new ApiException(ErrorCode.ATTACHMENT_GONE, "this attachment is no longer kept");
        }
        return attachment;
    }


    /**
     * 사진 한 장을 올린다.
     *
     * <p>행을 먼저 만들어 번호를 얻고 그 번호로 파일을 쓴다. 파일 쓰기가 실패하면 예외로 트랜잭션을
     * 되돌려 행을 남기지 않는다. 파일 없는 행이 남으면 화면이 깨진 사진을 보인다.
     */
    @Transactional
    public ChatAttachment upload(
        CurrentUser user,
        Long conversationId,
        String originalName,
        String contentType,
        long byteSize,
        InputStreamSource body) {
        access.requireOwnForUpload(user, conversationId);
        // 문서는 올린 이름의 확장자로 정하고 본문으로 확인한다. 사진은 지금처럼 content_type 으로 정한다
        String documentType = AttachmentDocuments.typeOf(originalName).orElse(null);
        String normalizedType = documentType == null ? normalize(contentType) : documentType;
        String extension = AttachmentStore.extensionFor(normalizedType)
            .filter(ignored -> documentType != null || normalizedType.startsWith("image/"))
            .orElseThrow(() -> new ApiException(
                ErrorCode.VALIDATION_FAILED, "only jpeg, png, gif and webp images and pdf, docx, pptx, xlsx, md, txt and csv files are accepted"));
        if (byteSize > properties.maxBytes()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the image is larger than the limit");
        }
        // 상한은 한 번 보낼 때의 장수다. 대화 전체를 세면 이미 보낸 사진 때문에 보관 기간 내내 더
        // 올리지 못한다. 문서도 같은 수로 센다(스펙 DECISION15).
        if (attachments.countByConversationIdAndMessageIdIsNullAndDeletedAtIsNull(conversationId) >= properties.maxFiles()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "too many images are waiting to be sent");
        }

        byte[] bytes = null;
        if ("image/jpeg".equals(normalizedType) || documentType != null) {
            try (InputStream in = body.getInputStream()) {
                bytes = in.readNBytes(Math.toIntExact(properties.maxBytes() + 1));
                if (bytes.length > properties.maxBytes()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "the image is larger than the limit");
                }
                if (documentType == null) {
                    bytes = MpoJpegNormalizer.normalize(bytes);
                } else {
                    bytes = AttachmentDocuments.acceptBody(documentType, bytes);
                    // CP949 CSV 를 UTF-8 로 바꾸면 한글이 2바이트에서 3바이트가 되어 상한을 넘을 수 있다
                    if (bytes.length > properties.maxBytes()) {
                        throw new ApiException(ErrorCode.VALIDATION_FAILED, "the document is larger than the limit");
                    }
                }
                byteSize = bytes.length;
            } catch (IOException ex) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "could not read the uploaded image", ex);
            }
        }
        Instant now = clock.instant();
        ChatAttachment attachment = attachments.save(ChatAttachment.of(
            conversationId,
            user.id(),
            displayName(originalName),
            normalizedType,
            byteSize,
            now.plus(Duration.ofDays(properties.retentionDays()))));
        attachment.nameStoredFile(AttachmentStore.storedName(attachment.id(), extension));

        try (InputStream in = bytes == null ? body.getInputStream() : new ByteArrayInputStream(bytes)) {
            store.save(attachment, in);
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "could not read the uploaded image", ex);
        }
        return attachment;
    }


    /**
     * 올린 사진의 줄인 사본을 만든다. 만들지 못해도 실패하지 않는다.
     *
     * <p>트랜잭션 밖에서 부른다. 화면은 고른 사진을 모두 동시에 올리므로, 업로드 트랜잭션 안에서 디코딩하면 동시
     * 업로드들이 디코딩하는 동안 데이터베이스 연결을 쥔다.
     */
    public void prepareSmall(ChatAttachment attachment) {
        if (attachment.isPhoto()) {
            images.prepareSmall(attachment);
        }
    }


    /** 사진 한 장의 본문을 연다. 지워졌으면 있었다는 것만 알린다. */
    public AttachmentContent read(CurrentUser user, Long conversationId, Long attachmentId) {
        ChatAttachment attachment = requireOwnAttachment(user, conversationId, attachmentId);
        if (!attachment.isVisible() || !readable(attachmentId, conversationId, user.id())) {
            throw new ApiException(ErrorCode.ATTACHMENT_GONE, "this attachment is no longer kept");
        }
        InputStream stream = store.open(attachment);
        try {
            if (!readable(attachmentId, conversationId, user.id())) {
                throw new ApiException(ErrorCode.ATTACHMENT_GONE, "this attachment is no longer kept");
            }
            return new AttachmentContent(attachment.contentType(), attachment.originalName(), attachment.byteSize(), stream);
        } catch (RuntimeException | Error failure) {
            try {
                stream.close();
            } catch (IOException ex) {
                failure.addSuppressed(ex);
            }
            throw failure;
        }
    }


    /** 보관 기간을 기다리지 않고 지운다. 이미 지워졌으면 아무것도 하지 않는다. 행은 남긴다. */
    public void deleteByUser(CurrentUser user, Long conversationId, Long attachmentId) {
        ChatAttachment attachment = requireOwnAttachment(user, conversationId, attachmentId);
        cleaner.delete(attachment, clock.instant(), () -> requireOwnAttachment(user, conversationId, attachmentId));
    }


    /**
     * 이 첨부들을 이 대화의 메시지에 묶을 수 있는지 메시지를 저장하기 전에 판정한다.
     *
     * <p>어느 까닭으로 거절했는지 갈라 알리지 않는다. 남의 번호와 없는 번호가 같은 응답이어야 번호를
     * 훑어 남의 것을 알아낼 수 없다. 하나 예외로, 통과하지 못한 것이 모두 요청자가 올렸지만 하루 정리로 지운 첨부이면
     * 그 번호를 담아 {@code ATTACHMENT_GONE} 으로 알린다(첨부 스펙 REQ7). 다른 까닭이 하나라도 섞이면 지금의 거절이다.
     *
     * @return 판정을 통과한 첨부들. 요청한 번호 순서다. 목록이 비었으면 빈 목록이다
     */
    public List<ChatAttachment> requireAttachable(Long requesterId, Long conversationId, List<Long> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return List.of();
        }
        if (attachmentIds.size() > properties.maxFiles()
            || new HashSet<>(attachmentIds).size() != attachmentIds.size()) {
            throw notAttachable();
        }
        List<ChatAttachment> found = attachments.findByConversationIdAndIdIn(conversationId, attachmentIds);
        if (found.size() != attachmentIds.size()) {
            throw notAttachable();
        }
        List<ChatAttachment> blocked = found.stream()
            .filter(it -> it.messageId() != null || it.isDraftImageCopy() || !it.isVisible()
                || !readable(it.id(), conversationId, it.uploadedByUserId()))
            .toList();
        if (!blocked.isEmpty()) {
            if (blocked.stream().allMatch(it -> it.isUnsentCleanedFor(requesterId))) {
                throw new UnsentAttachmentsGoneException(blocked.stream()
                    .sorted(Comparator.comparingInt(it -> attachmentIds.indexOf(it.id()))).map(ChatAttachment::id).toList());
            }
            throw notAttachable();
        }
        return found.stream()
            .sorted(Comparator.comparingInt(it -> attachmentIds.indexOf(it.id())))
            .toList();
    }


    /**
     * 저장한 메시지에 첨부들을 묶는다.
     *
     * <p>요청한 배열 순서로 0부터 자리를 준다. 각 조건부 갱신이 한 행을 바꾸지 못하면 그 사이에 다른 요청이
     * 먼저 묶었거나 지워진 것이므로 거절하고 트랜잭션 전체를 되돌린다.
     */
    @Transactional
    public void attach(Long messageId, Long conversationId, List<Long> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        for (int position = 0; position < attachmentIds.size(); position++) {
            int updated = attachments.attachToMessageAtPosition(
                messageId, conversationId, attachmentIds.get(position), position);
            if (updated != 1) {
                throw notAttachable();
            }
        }
    }


    /** 요청자가 소유한 비공개 에이전트에게만 대화에 보낸 문서의 참조를 넘긴다. */
    public String delegatedDocuments(Long userId, Long conversationId, Agent target) {
        if (!target.acceptsAttachmentsFrom(userId)) {
            return "";
        }
        List<ChatAttachment> owned = allOf(conversationId).stream()
            .filter(file -> userId.equals(file.uploadedByUserId()))
            .toList();
        return DocumentInputSection.of(properties.agentRoot(), conversationId, owned, clock.instant());
    }


    /**
     * Hermes 에 보낼 입력을 만든다. 사진이 놓인 자리와 파일 이름, 사진을 어떻게 볼지를 사용자가 쓴 글 앞에 붙인다.
     *
     * <p>이번 메시지의 사진을 런타임이 받는 장수까지 앞에서부터 줄인 사본으로 실행 입력에 함께 넣는다.
     * 바이트 예산을 넘으면 넣을 사진을 모두 더 작은 긴 변 단계와 낮춘 품질로 줄인다. 넣지 못한 사진과 지난 사진은 원본 조회 도구로 보게 한다.
     * 모든 보낸 첨부의 번호와 표시 크기를 복원한다. 원본 조회의 권한과 실패 경계는 ADR-20261202 /
     * attachment-inspect-tool 에 있다. 경로는 Hermes 컨테이너에서 보이는 {@code agentRoot} 로 적는다. 파일은 디스크 이름으로만 찾을 수 있고, 올릴 때의
     * 이름은 알아보라고 괄호로만 붙인다. 파일을 올리거나 고치는 도구에는 원본을 쓰라고 함께 적는다.
     *
     * <p>사진마다 이 대화에서 몇 번째 사진인지 붙인다. 디스크 이름은 첨부 번호라 여러 대화에 걸쳐 커지고,
     * 에이전트가 그 이름으로 사진을 가리키면 사용자는 화면에서 어느 사진인지 찾지 못한다. 순번은 메시지와
     * 메시지 안의 저장된 순서로 세므로 화면에 보이는 순서와 같고, 다시 시도해도 바뀌지 않는다.
     *
     * <p>사진이 없으면 한 글자도 붙이지 않는다. 붙이면 그만큼이 매 실행에 실린다. 저장하는 메시지 본문에는
     * 이것을 쓰지 않는다.
     */
    public AgentInput agentInput(Long conversationId, List<ChatAttachment> attached, String text) {
        return agentInput(conversationId, attached, embedded -> text, List.of(), List.of(), Integer.MAX_VALUE);
    }


    /**
     * 답장으로 집은 사진과 그림({@code extras})을 이번 메시지 사진과 한 예산으로 함께 넣는다. 이름표는 {@code labels} 의 같은 자리다.
     *
     * @param text 실제로 넣은 {@code extras} 의 이름표를 받아 질문 글을 만든다
     * @param maxImages 그 런타임이 실행 하나에 받는 이미지 수
     */
    public AgentInput agentInput(
        Long conversationId, List<ChatAttachment> attached, Function<Set<String>, String> text, List<ExtraImage> extras, List<String> labels,
        int maxImages) {
        List<ChatAttachment> all = allOf(conversationId);
        List<ChatAttachment> everySent = all.stream().filter(it -> it.messageId() != null).toList();
        attached = attached == null ? List.of() : attached;
        Long ownerUserId = everySent.isEmpty() ? null : everySent.getFirst().uploadedByUserId();
        boolean sameOwnerAndConversation = attached.stream()
            .allMatch(attachment -> attachment.uploadedByUserId().equals(ownerUserId)
                && conversationId.equals(attachment.conversationId()));
        if (!sameOwnerAndConversation) {
            throw notAttachable();
        }
        // 문서는 사진과 따로 「[이 대화의 문서 참조]」 구역으로 적는다. 사진 구역 뒤, 사용자가 쓴 글 앞이다
        String documents = DocumentInputSection.of(properties.agentRoot(), conversationId, all, clock.instant());
        List<ChatAttachment> sent = everySent.stream().filter(ChatAttachment::isPhoto).toList();
        attached = attached.stream().filter(ChatAttachment::isPhoto).toList();
        if (sent.isEmpty()) {
            List<RunImage> picked = extras.isEmpty()
                ? List.of() : images.embed(List.of(), Map.of(), extras, maxImages).extraImages(labels);
            return new AgentInput(documents + text.apply(labelsOf(picked)), picked);
        }
        String directory = AttachmentStore.agentConversationDirectory(properties.agentRoot(), ownerUserId, conversationId);
        Map<Long, Integer> order = orderInConversation(conversationId);
        Set<Long> retained = sent.stream()
            .filter(this::inspectable)
            .map(ChatAttachment::id)
            .collect(Collectors.toSet());
        EmbeddedImages embedded = images.embed(attached.stream().filter(it -> retained.contains(it.id())).toList(), order, extras, maxImages);
        Map<Long, AgentPhoto> prepared = embedded.photos().stream()
            .collect(Collectors.toMap(AgentPhoto::attachmentId, photo -> photo));
        List<AgentPhoto> photos = attached.stream()
            .map(attachment -> retained.contains(attachment.id()) && prepared.containsKey(attachment.id())
                ? prepared.get(attachment.id())
                : new AgentPhoto(attachment.id(), order.get(attachment.id()), null))
            .toList();
        String files = sent.stream()
            .map(it -> "- " + order.get(it.id()) + "번째 사진: attachment_id=" + it.id()
                + (retained.contains(it.id())
                    ? ", 원본 표시 크기=" + inspection.displaySize(it) + ", 파일=" + it.storedName() + " (올린 이름: "
                        + it.originalName() + ")"
                    : " [보관 종료]"))
            .collect(Collectors.joining("\n"));
        Set<Long> attachedIds = attached.stream().map(ChatAttachment::id).collect(Collectors.toSet());
        List<Long> pastIds = sent.stream()
            .map(ChatAttachment::id)
            .filter(id -> !attachedIds.contains(id) && retained.contains(id))
            .toList();
        List<RunImage> picked = embedded.extraImages(labels);
        List<Integer> toOpen = Stream.concat(
            attached.stream().filter(it -> retained.contains(it.id()) && !prepared.get(it.id()).embedded()),
            embedded.missingInspectable(extras).stream())
            .map(it -> order.get(it.id()))
            .sorted()
            .toList();
        String input = "[이 대화의 사진 참조]\n"
            + directory + "\n"
            + files + "\n"
            + "\n"
            + PhotoInputGuidance.of(photos, pastIds.size(), toOpen)
            + "작은 글자·가격·품번을 묻거나 지난 사진을 다시 물으면 attachment_inspect로 원본을 자동 조회한다.\n"
            + "GIF/WebP는 첫 표시 프레임만 본다. 움직임과 뒤 프레임을 확인했다고 답하지 않는다.\n"
            + "attachment_id는 위 참조를 쓰며 호출 하나에 한 장을 본다. 큰 원본은 EXIF 표시 원본 좌표"
            + " region=[x1,y1,x2,y2]로 필요한 영역을 먼저 조회한다. 오른쪽·아래 끝은 제외한다.\n"
            + "큰 사진의 위치를 모르면 overview=true로 축소 전체 개요를 먼저 보고 원본 region을 고른다."
            + " overview와 region은 함께 쓰지 않는다. 개요만 보고 작은 글자를 읽었다고 하지 않는다.\n"
            + "한도 오류는 개요 또는 작은 영역으로 다시 조회한다. 사진마다 최대 3회, 실행 전체 최대 90회다.\n"
            + "native 이미지가 없거나 만료·삭제·거절이면 보았다고 하지 말고 판독 실패를 알린다."
            + " 사용자에게 재업로드나 분할 전송을 요구하지 않는다. read_file로 사진을 읽지 않는다.\n"
            + "파일을 올리거나 고치는 도구에는 위 목록의 원본 파일을 쓴다.\n"
            + "사용자에게 사진을 가리킬 때는 파일 이름 대신 몇 번째 사진인지로 적는다.\n"
            + "\n"
            + documents + text.apply(labelsOf(picked));
        List<RunImage> hermesImages = Stream.concat(
            photos.stream()
                .filter(AgentPhoto::embedded)
                .map(photo -> new RunImage(photo.ordinal() + "번째 사진", photo.dataUrl())),
            picked.stream())
            .toList();
        mediaEvents.referenced(conversationId, pastIds);
        return new AgentInput(input, hermesImages);
    }


    private static Set<String> labelsOf(List<RunImage> images) {
        return images.stream().map(RunImage::label).collect(Collectors.toSet());
    }


    /** 보낸 사진의 파일이 남아 볼 수 있다. 답장으로 집은 사진을 검사할 때도 쓴다(스펙 chat-reference REQ9). */
    public boolean inspectable(ChatAttachment attachment) {
        return attachment.isPhoto()
            && attachment.isVisible()
            && attachment.expiresAt().isAfter(clock.instant())
            && latest(
                () -> attachments
                    .existsByIdAndConversationIdAndUploadedByUserIdAndMessageIdIsNotNullAndDeletedAtIsNullAndExpiresAtAfter(
                        attachment.id(),
                        attachment.conversationId(),
                        attachment.uploadedByUserId(),
                        clock.instant()));
    }


    private boolean readable(Long id, Long conversationId, Long owner) {
        return latest(() -> attachments.existsReadable(id, conversationId, owner));
    }


    /** 호출자의 옛 snapshot과 엔티티 캐시를 피하여 응답 직전 상태를 읽는다. */
    private boolean latest(BooleanSupplier query) {
        var read = new TransactionTemplate(transactions);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read.setReadOnly(true);
        return Boolean.TRUE.equals(read.execute(status -> query.getAsBoolean()));
    }


    /**
     * 메시지에 묶인 사진을 화면에 보이는 차례로 세어 첨부 번호마다 1부터 매긴 순번을 돌려준다. 문서는 따로 센다(DocumentInputSection).
     *
     * <p>화면은 메시지 순서로 묶고 한 메시지 안에서는 저장한 순서로 보인다. 첨부 번호로만 세면 한 창에서
     * 올려 둔 사진을 다른 창의 사진보다 늦게 보냈을 때 순번이 어긋난다.
     */
    public Map<Long, Integer> orderInConversation(Long conversationId) {
        Map<Long, Integer> order = new HashMap<>();
        attachments.findByConversationIdOrderByMessageIdAscPositionAsc(conversationId).stream()
            .filter(attachment -> attachment.messageId() != null && attachment.isPhoto())
            .forEach(attachment -> order.put(attachment.id(), order.size() + 1));
        return order;
    }


    /** 그 대화의 첨부를 메시지와 메시지 안의 자리 순으로 돌려준다. 지난 대화에 자리를 남기려고 지워진 것도 담는다. */
    public List<ChatAttachment> allOf(Long conversationId) {
        return attachments.findByConversationIdOrderByMessageIdAscPositionAsc(conversationId);
    }


    /** {@link #allOf} 를 그 메시지들에 묶인 것으로 좁힌다. 나눠 받은 이력이 받은 줄의 첨부만 읽는다. */
    public List<ChatAttachment> ofMessages(Long conversationId, List<Long> messageIds) {
        return messageIds.isEmpty() ? List.of() : attachments.findByConversationIdAndMessageIdInOrderByMessageIdAscPositionAsc(conversationId, messageIds);
    }


    private ChatAttachment requireOwnAttachment(CurrentUser user, Long conversationId, Long attachmentId) {
        access.requireOwn(user, conversationId);
        return attachments
            .findByIdAndConversationId(attachmentId, conversationId)
            .orElseThrow(
                () -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
    }


    private static ApiException notAttachable() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "these attachments cannot be sent with this message");
    }


    /** {@code image/JPEG; charset=...} 같은 값을 비교할 수 있게 매개변수를 떼고 소문자로 맞춘다. */
    private static String normalize(String contentType) {
        if (contentType == null) {
            return null;
        }
        int separator = contentType.indexOf(';');
        String bare = separator < 0 ? contentType : contentType.substring(0, separator);
        return bare.strip().toLowerCase(Locale.ROOT);
    }


    /**
     * 화면과 Hermes 입력에 보일 이름을 만든다.
     *
     * <p>이 이름은 Hermes 입력에 그대로 실린다. 줄바꿈이 섞이면 올린 이름으로 입력에 줄을 끼워 넣을 수
     * 있어 제어 문자와 줄 구분 문자를 모두 공백으로 바꾼다.
     */
    private static String displayName(String originalName) {
        if (originalName == null) {
            return FALLBACK_NAME;
        }
        String name = originalName.replaceAll("[\\p{Cc}\\u2028\\u2029]", " ").strip();
        if (name.isEmpty()) {
            return FALLBACK_NAME;
        }
        return name.length() <= ORIGINAL_NAME_LIMIT ? name : name.substring(0, ORIGINAL_NAME_LIMIT);
    }
}
