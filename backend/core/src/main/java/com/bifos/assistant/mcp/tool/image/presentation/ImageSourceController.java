package com.bifos.assistant.mcp.tool.image.presentation;

import com.bifos.assistant.chat.attachment.application.dto.InspectedImage;
import com.bifos.assistant.mcp.tool.image.application.ImageSourceService;
import com.bifos.assistant.mcp.tool.image.application.dto.ImageSourceResult;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * profile 의 hook 이 그림을 고칠 바탕 사진을 받아 가는 경로다(ADR-20261120 / image-source).
 *
 * <p>계약은 {@code hermes/plugins/fos-ctx/README.md} 의 「그림을 고칠 사진을 받는다」 가 갖는다. 인증은 {@code /mcp} 와 같은 profile 토큰이다.
 * <b>이 경로는 404 를 내지 않는다.</b> hook 이 404 를 이 경로가 없는 옛 Control Plane 으로 읽는다.
 */
@RestController
@RequiredArgsConstructor
public class ImageSourceController {
    /** 링크 가리킴으로 받은 주소를 fos-ctx 에 돌려주는 응답 머리다. */
    public static final String LINK_HEADER = "X-Image-Source-Link";
    /** 그 링크를 비서가 그 대화에서 찾은 주소로 받았음을 알리는 응답 머리다. 값은 {@code 1} 이고 사용자가 보낸 링크에는 없다. */
    public static final String FOUND_HEADER = "X-Image-Source-Found";
    /** 웹 페이지의 어느 사진 후보를 받았는지 알리는 응답 머리다. 값은 {@code PreviewSource} 의 이름뿐이고 페이지의 글이나 주소를 싣지 않는다. */
    public static final String PREVIEW_HEADER = "X-Image-Source-Preview";

    private final ImageSourceService sources;


    @PostMapping("/internal/hermes/image-source")
    public ResponseEntity<byte[]> read(@AuthenticationPrincipal Object principal, @RequestBody(required = false) JsonNode body) {
        if (!(principal instanceof McpPrincipal mcp)) {
            throw new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "call context is invalid");
        }
        ImageSourceResult result = sources.read(mcp, body);
        InspectedImage image = result.image();
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (result.link() != null) {
            // 받은 링크의 정해진 꼴이다. fos-ctx 가 그림 올리기의 source_links 로 남긴다(ADR-20261120 / link-image-source).
            response.header(LINK_HEADER, result.link());
        }
        if (result.found()) {
            // fos-ctx 가 그림 올리기의 found_links 로 남긴다. 화면의 「비서가 찾음」 이 된다(ADR-20261121 / found-link-image-source).
            response.header(FOUND_HEADER, "1");
        }
        if (result.preview() != null) {
            // fos-ctx 가 대표 사진이 아닌 후보면 그림 결과에 한 줄을 덧붙인다(설계 tool-fallback 의 「링크 사진 후보」).
            response.header(PREVIEW_HEADER, result.preview().word());
        }
        return response
            .contentType(MediaType.parseMediaType(image.contentType()))
            .contentLength(image.bytes().length)
            .body(image.bytes());
    }
}
