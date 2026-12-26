package com.bifos.assistant.notification.infra.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.NotificationContents;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 새 알림의 저장 경로가 평문을 데이터베이스에 넣지 않는지 확인한다(ADR-20261008 / data-encryption). */
class NotificationWritesTest {

    private static final String TITLE = "평문-표식-7301 병원 예약";
    private static final String BODY = "평문-표식-7302 내일 오전 10시";


    @Test
    @DisplayName("암호화가 켜져 있으면 넣는 순간의 두 칸은 빈 글이고 넣은 뒤에 암호화한다")
    void insertsEmptyTextThenSeals() {
        EntityManager entityManager = mock(EntityManager.class);
        NotificationContents contents = mock(NotificationContents.class);
        when(contents.sealing()).thenReturn(true);
        List<String> persisted = new ArrayList<>();
        doAnswer(invocation -> {
            Notification inserted = invocation.getArgument(0);
            persisted.add(inserted.storedTitle());
            persisted.add(inserted.storedBody());
            return null;
        }).when(entityManager).persist(any());
        NotificationWritesImpl writes = new NotificationWritesImpl(entityManager, contents);

        List<Notification> saved = writes.saveAllAndFlush(List.of(notification(), notification()));

        assertThat(persisted).hasSize(4).containsOnly("");
        saved.forEach(notification -> {
            verify(contents).seal(notification);
            assertThat(notification.title()).isEqualTo(TITLE);
            assertThat(notification.body()).isEqualTo(BODY);
        });
    }


    @Test
    @DisplayName("KEK 가 없는 설치는 평문과 빈 key 칸으로 넣고 암호화하지 않는다")
    void storesPlaintextWithoutKek() {
        EntityManager entityManager = mock(EntityManager.class);
        TextCipher cipher = mock(TextCipher.class);
        when(cipher.enabled()).thenReturn(false);
        NotificationWritesImpl writes = new NotificationWritesImpl(entityManager, new NotificationContents(cipher));

        Notification saved = writes.save(notification());

        verify(entityManager).persist(saved);
        verify(cipher, never()).seal(anyLong(), anyString(), anyString());
        assertThat(saved.storedTitle()).isEqualTo(TITLE);
        assertThat(saved.storedBody()).isEqualTo(BODY);
        assertThat(saved.contentKeyId()).isNull();
    }


    private static Notification notification() {
        return Notification.of(973_001L, NotificationKind.TASK_FAILED, TITLE, BODY, null);
    }
}
