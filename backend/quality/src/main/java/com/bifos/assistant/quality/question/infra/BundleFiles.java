package com.bifos.assistant.quality.question.infra;

import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 이미지에 든 묶음 파일을 읽는다. 파일은 문항의 원본이 아니라 개발 PR 이 평가 DB 로 보내는 글이다. */
@Component
public class BundleFiles {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SUFFIX = ".json";

    private final ResourceLoader loader;
    private final String folder;


    @Autowired
    public BundleFiles(LiveProperties<QualityProperties> properties, ResourceLoader loader) {
        this(loader, properties.current().bundleLocation());
    }


    public BundleFiles(ResourceLoader loader, String location) {
        this.loader = loader;
        folder = location.endsWith("/") ? location : location + "/";
    }


    /**
     * 파일 이름순이다.
     *
     * @throws IllegalStateException 폴더를 읽지 못하거나 파일이 하나도 없으면. 조용히 넘어가면 배포한 문항이 들어오지 않은 것을 모른다
     */
    public List<Resource> list() {
        Resource[] files;
        try {
            files = new PathMatchingResourcePatternResolver(loader).getResources(folder + "*" + SUFFIX);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot list eval bundles at " + folder, ex);
        }
        if (files.length == 0) {
            throw new IllegalStateException("no eval bundles at " + folder);
        }
        return Arrays.stream(files).sorted(Comparator.comparing(Resource::getFilename)).toList();
    }


    /** @throws IllegalStateException 읽지 못하거나 묶음의 모양이 아니면 */
    public BundleFile read(Resource file) {
        String name = String.valueOf(file.getFilename());
        try (InputStream in = file.getInputStream()) {
            return BundleFile.of(name.substring(0, name.length() - SUFFIX.length()), JSON.readTree(in));
        } catch (IOException | JacksonException ex) {
            throw new IllegalStateException("cannot read eval bundle " + name + ": " + ex.getMessage(), ex);
        }
    }
}
