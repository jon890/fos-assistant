package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * 이미지에 실린 지시문 사본({@code instructions/<열쇠>.md})을 읽는 유일한 운영 코드다. 지시문이 한 줄도 없는 DB 를
 * {@link InstructionStartup} 이 처음 채울 때와 {@link InstructionCheck} 가 배포하기 전에 볼 때만 부른다.
 *
 * <p>사본은 원본이 아니다. 줄이 하나라도 있는 DB 의 글을 정하는 데 쓰지 않는다. 다른 클래스가 사본을 읽지 않는지는 {@code test/repo/instruction-copies.test.ts} 가 본다.
 */
@Component
public class InstructionCopies {

    private static final String LOCATION = "classpath:instructions/*.md";


    /**
     * 모든 사본이다.
     *
     * @throws IllegalStateException 머리를 읽지 못했거나 파일 이름이 머리의 열쇠와 다를 때
     */
    Map<InstructionId, InstructionDocument> read() {
        Map<InstructionId, InstructionDocument> copies = new TreeMap<>();
        for (Resource resource : resources(LOCATION)) {
            InstructionDocument copy = InstructionDocument.parse(text(resource));
            InstructionId id = copy.id();
            if (!(id.key() + ".md").equals(resource.getFilename())) {
                throw new IllegalStateException("지시문 사본의 파일 이름이 머리의 열쇠와 다르다: " + resource.getFilename());
            }
            copies.put(id, copy);
        }
        return copies;
    }


    static Resource[] resources(String location) {
        try {
            return new PathMatchingResourcePatternResolver(InstructionCopies.class.getClassLoader()).getResources(location);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    static String text(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
