package com.bifos.assistant.chat.attachment.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;

/**
 * 보내려는 첨부 가운데 요청자가 올렸지만 하루가 지나 지운 것이 있어 보내지 못했다(첨부 스펙 REQ7).
 *
 * <p>응답에 그 번호를 담아 화면이 그 파일만 빼고 다시 보내게 한다. 요청자의 첨부만 담으므로 남의 첨부가 있는지는 드러나지 않는다.
 */
public class UnsentAttachmentsGoneException extends ApiException {

    private final List<Long> goneAttachmentIds;


    public UnsentAttachmentsGoneException(List<Long> goneAttachmentIds) {
        super(ErrorCode.ATTACHMENT_GONE, "these attachments were removed a day after upload without being sent");
        this.goneAttachmentIds = List.copyOf(goneAttachmentIds);
    }


    @Override
    public List<Long> goneAttachmentIds() {
        return goneAttachmentIds;
    }
}
