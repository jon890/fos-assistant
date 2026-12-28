package com.bifos.assistant.chat.photo.presentation;

import com.bifos.assistant.chat.photo.application.service.AnswerPhotoService;
import com.bifos.assistant.chat.photo.application.dto.KeptPhoto;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 비서 답의 결과 항목 사진이다. 휴대폰이 쇼핑몰에 직접 닿지 않게 서버가 받아 전한다. */
@RestController
@RequiredArgsConstructor
public class AnswerPhotoController {
    /** 브라우저가 같은 사진을 다시 묻지 않게 하는 기간이다. 서버 보관 기간보다 길지 않게 둔다. */
    private static final Duration BROWSER_CACHE = Duration.ofHours(1);

    private final AnswerPhotoService photos;
    private final CurrentUserProvider currentUser;


    @GetMapping("/api/v1/chat/conversations/{conversationId}/messages/{messageId}/photo")
    public ResponseEntity<byte[]> read(
        @PathVariable UUID conversationId, @PathVariable Long messageId, @RequestParam("url") String url) {
        KeptPhoto photo = photos.read(currentUser.require(), conversationId, messageId, url);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(photo.contentType()))
            .contentLength(photo.bytes().length)
            .cacheControl(CacheControl.maxAge(BROWSER_CACHE).cachePrivate())
            // 받은 바이트를 브라우저가 다른 형식으로 짐작해 그리지 않게 한다
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; sandbox")
            .body(photo.bytes());
    }
}
