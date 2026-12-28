package com.bifos.assistant.followup.infra;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 할 일의 시작 글과 시작 표시를 {@code follow_up.detail_json} 에 사용자 단위로 암호화해 적고 읽는다(ADR-20261008 / data-encryption).
 *
 * <p>AAD 는 사용자와 할 일의 공개 번호로 정한다. 공개 번호는 줄을 넣을 때
 * 정해지므로 줄을 넣은 뒤 같은 트랜잭션에서 적는다. 다른 할 일로 옮긴 암호문은 열리지 않는다.
 */
@Component
@RequiredArgsConstructor
public class FollowUpStartDetails {

    private final TextCipher cipher;


    /** 넣은 줄에 적는다. 암호화가 꺼져 있으면 평문이고 key 가 비어 있다. 적을 것이 없으면 칸을 비운다. 결제 할 일에는 시작 표시만 적는다. */
    public void write(FollowUp row, StartDetail detail) {
        if (detail.blank()) {
            row.clearDetail();
            return;
        }
        if (detail.hasStartText() && row.paymentActionId() != null) {
            throw new IllegalStateException("a payment follow-up cannot hold a start text");
        }
        String plain = detail.encode();
        SealedText sealed = cipher.seal(row.userId(), aad(row), plain).orElseGet(() -> new SealedText(plain, null));
        row.keepStart(sealed.content(), sealed.keyId());
    }


    /** 시작 글도 시작 표시도 없는 할 일과 풀지 못한 글은 비어 있다. */
    public Optional<StartDetail> read(FollowUp row) {
        if (row.detailJson() == null) {
            return Optional.empty();
        }
        return (row.detailKeyId() == null
            ? Optional.of(row.detailJson())
            : cipher.open(row.detailKeyId(), row.userId(), aad(row), row.detailJson()))
                .flatMap(StartDetail::decode);
    }


    private static String aad(FollowUp row) {
        return "follow_up_detail:user:" + row.userId() + ":id:" + row.publicId();
    }
}
