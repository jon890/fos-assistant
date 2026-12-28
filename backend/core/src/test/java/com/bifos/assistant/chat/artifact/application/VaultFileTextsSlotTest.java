package com.bifos.assistant.chat.artifact.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.dto.VaultFileText;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 읽기 자리를 얻기 전에는 암호문 본문을 함께 가져오는 행을 조회하지 않는지 본다(docs/features/agent/file-space-read/design.md 의 「읽기의 흐름」). */
class VaultFileTextsSlotTest {

    @Test
    @DisplayName("읽기 자리 둘이 모두 찼으면 세 번째 요청은 자리가 날 때까지 보관 행을 조회하지 않아 큰 암호문을 쥐고 기다리지 않는다")
    void waitingReadDoesNotLoadRow() throws Exception {
        ChatArtifactRepository rows = mock(ChatArtifactRepository.class);
        ArtifactVaultBodies bodies = mock(ArtifactVaultBodies.class);
        ArtifactVaultMeta metas = mock(ArtifactVaultMeta.class);
        ChatArtifact root = mock(ChatArtifact.class);
        when(root.path()).thenReturn("notes.txt");
        when(rows.findByIdAndVaultUserIdAndVaultBundleIdIsNullAndDeletedAtIsNull(anyLong(), anyLong())).thenReturn(Optional.of(root));
        when(metas.open(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        CountDownLatch opened = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        when(bodies.open(root)).thenAnswer(call -> {
            opened.countDown();
            release.await(10, TimeUnit.SECONDS);
            return "글".getBytes(StandardCharsets.UTF_8);
        });
        VaultFileTexts texts = new VaultFileTexts(rows, bodies, metas, null);

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<VaultFileText>> reads = new ArrayList<>();
            reads.add(pool.submit(() -> texts.text(1L, 10L, 0, 100)));
            reads.add(pool.submit(() -> texts.text(1L, 10L, 0, 100)));
            assertThat(opened.await(5, TimeUnit.SECONDS)).isTrue();
            reads.add(pool.submit(() -> texts.text(1L, 10L, 0, 100)));
            Thread.sleep(300);

            assertThat(mockingDetails(rows).getInvocations()).hasSize(2);

            release.countDown();
            for (Future<VaultFileText> read : reads) {
                assertThat(read.get(15, TimeUnit.SECONDS).status()).isEqualTo(VaultFileText.Status.READ);
            }
            assertThat(mockingDetails(rows).getInvocations()).hasSize(3);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
