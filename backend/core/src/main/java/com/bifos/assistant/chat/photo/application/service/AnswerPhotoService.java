package com.bifos.assistant.chat.photo.application.service;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.dto.SavedAnswer;
import com.bifos.assistant.chat.photo.application.dto.KeptPhoto;
import com.bifos.assistant.chat.photo.config.AnswerPhotoProperties;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.net.PublicAddresses;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 비서 답의 결과 항목 사진을 전한다(docs/features/chat/result-photo/spec.md).
 *
 * <p>어느 사진을 보일지는 모델이 답의 {@code <item image="...">} 에 정한다. 서버는 안전 경계만 본다. 내 대화의 그 답에 적힌 주소만 받고, 답을 저장한 뒤
 * 보이는 기간이 지나면 받지 않는다. 받기와 보관은 {@link PhotoKeeper} 가 맡는다.
 *
 * <p>요청이 주소를 정하지 못하게 답에 적힌 주소와 글자 그대로 같을 때만 받는다. 아무 주소나 대신 받아 주는 길이 되지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class AnswerPhotoService {
    /** 화면의 결과 블록 파서와 같은 주소 상한이다. */
    public static final int MAX_URL_CHARS = 2000;

    private final ConversationAccess access;
    private final AnswerTexts answers;
    private final PhotoKeeper keeper;
    private final AnswerPhotoProperties properties;
    private final Clock clock;


    /**
     * @throws ApiException {@link ErrorCode#ANSWER_PHOTO_UNKNOWN} 은 그 답이나 그 답의 사진 칸에 없을 때,
     * {@link ErrorCode#ANSWER_PHOTO_EXPIRED} 는 보이는 기간이 지났을 때, {@link ErrorCode#ANSWER_PHOTO_UNAVAILABLE} 은 받지 못했을 때다
     */
    public KeptPhoto read(CurrentUser user, UUID conversationId, Long messageId, String url) {
        Long id = access.requireOwnId(user, conversationId);
        SavedAnswer answer = answers.answer(id, messageId).orElseThrow(AnswerPhotoService::unknown);
        if (url == null || !written(answer.content(), url)) {
            throw unknown();
        }
        if (!answer.createdAt().plus(properties.showFor()).isAfter(clock.instant())) {
            throw new ApiException(ErrorCode.ANSWER_PHOTO_EXPIRED, "answer photo is no longer shown");
        }
        return keeper.read(httpsUri(url));
    }


    /** 답의 결과 블록 항목 가운데 사진 칸이 그 주소와 같은 항목이 있으면 참이다. */
    static boolean written(String content, String url) {
        return AnswerBlocks.blocks(content).stream()
            .filter(block -> block.kind() == AnswerBlocks.Kind.RESULT)
            .flatMap(block -> block.result().items().stream())
            .map(item -> item.attributes().get("image"))
            .filter(Objects::nonNull)
            .map(AnswerBlocks::trim)
            .anyMatch(url::equals);
    }


    /** 답에 적힌 주소를 받을 주소로 바꾼다. 한글 같은 ASCII 밖 글자는 링크 사진 받기의 페이지 사진 주소와 같이 UTF-8 퍼센트 인코딩한다. */
    static URI httpsUri(String url) {
        if (url.length() > MAX_URL_CHARS) {
            throw unavailable();
        }
        try {
            URI uri = new URI(PublicAddresses.asciiEncoded(url));
            if (uri.getScheme() == null || !"https".equals(uri.getScheme().toLowerCase(Locale.ROOT)) || uri.getHost() == null) {
                throw unavailable();
            }
            return uri;
        } catch (URISyntaxException ex) {
            throw unavailable();
        }
    }


    private static ApiException unknown() {
        return new ApiException(ErrorCode.ANSWER_PHOTO_UNKNOWN, "this photo is not in the answer");
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.ANSWER_PHOTO_UNAVAILABLE, "answer photo is not usable");
    }
}
