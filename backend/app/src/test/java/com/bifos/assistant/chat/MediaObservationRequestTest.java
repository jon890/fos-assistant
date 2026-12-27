package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.attachment.domain.type.ObservationCoverageMode;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.attachment.application.dto.MediaObservationInput;
import com.bifos.assistant.chat.attachment.application.dto.ObservationProvenance;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import com.bifos.assistant.chat.attachment.domain.type.ObservationStatus;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.error.ErrorCode;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

class MediaObservationRequestTest extends ObservationFixture {
    @Test
    @DisplayName("같은 UUID 재시도는 revision을 보존하고 다른 본문은 거부하며 UUID는 첨부별로 격리한다")
    void scopesDuplicateUuidToAttachmentAndPreservesEncryptedBody() {
        UUID request = UUID.randomUUID();
        var first = record(0, request, input("첫 픽셀"), model());
        assertThat(record(0, request, input("첫 픽셀"), model())).isEqualTo(first);
        code(() -> record(0, request, input("다른 본문"), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        var otherPhoto = photo(owner, conversation, MediaObservationPixelFixture.gif(2));
        var second = service.record(owner, conversation.id(), otherPhoto.id(), 0, request, input("둘째 픽셀"), model());
        assertThat(second.revision()).isEqualTo(1);
        assertThat(service.list(owner, conversation.id(), null, 10)).containsExactly(first, second);
        assertThat(observations.count()).isEqualTo(2);
        for (var row : observations.findAll()) {
            assertThat(row.bodyKeyId()).isNotNull();
            assertThat(row.body()).doesNotContain("픽셀");
            assertThat(bodies.open(row, owner.id())).isPresent();
        }
    }


    @Test
    @DisplayName("서비스 재생성 뒤에도 수락한 UUID마다 처음 만든 revision을 돌려준다")
    void restoresEveryAcceptedRequestAfterServiceRestart() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        var first = record(0, a, input(), model());
        clock.advance(Duration.ofSeconds(1));
        var second = record(1, b, input(), changedModel());
        var restarted = local(store, bodies, observations, attachments, access);
        assertThat(restarted.record(owner, conversation.id(), photo.id(), 0, a, input(), model()))
            .isEqualTo(first);
        assertThat(restarted.record(owner, conversation.id(), photo.id(), 1, b, input(), changedModel()))
            .isEqualTo(second);
        code(() -> record(1, b, input("변경"), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        code(() -> record(0, UUID.randomUUID(), input(), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        assertThat(observations.count()).isEqualTo(2);
    }


    @Test
    @DisplayName("고정 배열 해시에 null을 포함하고 서버 시각을 제외한다")
    void hashesFixedArrayIncludingNullAndExcludingServerTimestamp() throws Exception {
        UUID id = UUID.randomUUID();
        var source = model();
        var first = record(0, id, input(), source);
        jdbc.update(
            "update media_observation set request_hash=? where request_id=?",
            "773b2831653352837aa15a2ac9a8083629014e353d72a46612f7ddbf51a69b33",
            id.toString());
        var changedTimestamp = new ObservationProvenance(
            source.kind(),
            source.executionId(),
            source.provider(),
            source.providerVersion(),
            source.model(),
            source.modelVersion(),
            source.schemaVersion(),
            source.promptVersion(),
            NOW);
        assertThat(record(0, id, input(), changedTimestamp)).isEqualTo(first);
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] fixed = json.writeValueAsBytes(Arrays.asList(
            0L,
            input(),
            source.kind(),
            source.executionId(),
            source.provider(),
            source.providerVersion(),
            source.model(),
            source.modelVersion(),
            1,
            "media-observation-v1"));
        assertThat(observations.findAll().getFirst().requestHash())
            .isEqualTo("773b2831653352837aa15a2ac9a8083629014e353d72a46612f7ddbf51a69b33")
            .isEqualTo(HexFormat.of().formatHex(digest.digest(fixed)));
        var changedModel = new ObservationProvenance(
            source.kind(),
            123L,
            source.provider(),
            source.providerVersion(),
            "another-model",
            source.modelVersion(),
            1,
            source.promptVersion(),
            null);
        code(() -> record(0, id, input(), changedModel), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
    }


    @Test
    @DisplayName("coverage와 버전 변경은 저장된 요청 해시와 충돌한다")
    void detectsCoverageAndVersionChangesInPersistedRequestHash() {
        UUID id = UUID.randomUUID();
        record(0, id, input(), model());
        var differentCoverage = new MediaObservationInput(
            ObservationStatus.SUCCEEDED,
            input().summary(),
            List.of(),
            List.of(),
            new MediaObservationInput.Coverage(ObservationCoverageMode.OVERVIEW, null, null),
            input().evidence(),
            null);
        code(() -> record(0, id, differentCoverage, model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        var differentVersion = new ObservationProvenance(
            ObservationProvenanceKind.MODEL_RESULT,
            123L,
            "provider",
            null,
            "model",
            "another-version",
            1,
            "media-observation-v1",
            null);
        code(() -> record(0, id, input(), differentVersion), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        code(() -> record(1, id, input(), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        assertThat(observations.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("본문을 열 수 없어도 사용자 수정은 보호한다")
    void protectsUserCorrectionEvenWhenItsBodyCannotBeOpened() {
        UUID old = UUID.randomUUID();
        var first = record(0, old, input(), model());
        var user = new ObservationProvenance(
            ObservationProvenanceKind.USER_CORRECTION,
            null,
            null,
            null,
            null,
            null,
            1,
            "media-observation-v1",
            null);
        var correction = new MediaObservationInput(
            ObservationStatus.SUCCEEDED,
            "사용자 정정",
            List.of(),
            List.of(),
            input().coverage(),
            new MediaObservationInput.Evidence(ObservationProvenanceKind.USER_CORRECTION, "USER_CORRECTION"),
            null);
        var corrected = record(1, UUID.randomUUID(), correction, user);
        code(() -> record(2, UUID.randomUUID(), input(), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        assertThat(service.list(owner, conversation.id(), null, 10).getFirst()).isEqualTo(corrected);
        assertThat(corrected.observation().summary()).isEqualTo("사용자 정정");
        assertThat(observations.count()).isEqualTo(2);
        jdbc.update("update media_observation set body='broken' where revision=2");
        code(() -> record(2, UUID.randomUUID(), input(), model()), ErrorCode.MEDIA_OBSERVATION_CONFLICT);
        assertThat(record(0, old, input(), model())).isEqualTo(first);
        var current = service.list(owner, conversation.id(), null, 10).getFirst();
        assertThat(current.revision()).isEqualTo(2);
        assertThat(current.provenance().kind()).isEqualTo(ObservationProvenanceKind.USER_CORRECTION);
        assertThat(current.observation()).isNull();
        assertThat(observations.count()).isEqualTo(2);
    }


    @Test
    @DisplayName("같은 분석 조건의 새 UUID는 앞 결과를 재사용하지 않고 새 revision을 만든다")
    void createsNewRevisionForSameConditionWithNewUuid() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        var first = record(0, a, input(), model());
        var second = record(1, b, input("다른 실행의 본문"), model());
        assertThat(first.revision()).isEqualTo(1);
        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.observation().summary()).isEqualTo("다른 실행의 본문");
        assertThat(observations.findAll())
            .extracting(row -> row.requestId())
            .containsExactlyInAnyOrder(a.toString(), b.toString());
        assertThat(record(0, a, input(), model())).isEqualTo(first);
    }


    @Test
    @DisplayName("같은 첨부의 같은 요청 UUID 줄은 DB 유일 제약이 막는다")
    void rejectsDuplicateRequestIdForSameAttachmentInDatabase() {
        UUID id = UUID.randomUUID();
        record(0, id, input(), model());
        assertThatThrownBy(() -> jdbc.update(
            "insert into media_observation (attachment_id,conversation_id,owner_user_id,revision,source_fingerprint,"
                + "status,provenance_kind,schema_version,prompt_version,request_id,request_hash,created_at,expires_at) "
                + "select attachment_id,conversation_id,owner_user_id,revision+1,source_fingerprint,status,provenance_kind,"
                + "schema_version,prompt_version,request_id,request_hash,created_at,expires_at from media_observation"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(observations.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("응답 SQL 실패 뒤에도 저장한 revision을 보존하고 재시도는 원래 시각을 반환한다")
    void preservesCommittedRevisionWhenResponseSqlFailsAndRetryReturnsOriginalTimestamp() {
        UUID id = UUID.randomUUID();
        var broken = fail(
            ChatAttachmentRepository.class,
            attachments,
            "existsByIdAndConversationIdAndUploadedByUserIdAndMessageIdIsNotNullAndDeletedAtIsNullAndExpiresAtAfter",
            2);
        assertThatThrownBy(() -> local(store, bodies, observations, broken, access)
            .record(owner, conversation.id(), photo.id(), 0, id, input(), model()))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(observations.count()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(2));
        var retried = record(0, id, input(), model());
        assertThat(retried.revision()).isEqualTo(1);
        assertThat(retried.provenance().observedAt()).isEqualTo(NOW);
        assertThat(observations.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("소유자 SQL 실패는 본문 없음으로 바꾸지 않고 전파한다")
    void propagatesOwnerSqlFailureWithoutContentUnavailableFallback() {
        var broken = fail(ConversationRepository.class, conversations, "findByIdAndUserIdAndDeletedAtIsNull", 1);
        assertThatThrownBy(
            () -> local(store, bodies, observations, attachments, new ConversationAccess(broken))
                .list(owner, conversation.id(), null, 10))
                    .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(observations.count()).isZero();
    }
}
