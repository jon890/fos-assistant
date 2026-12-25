package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ser.std.StdSerializer;

/** 모델에게 줄 조회 결과를 JSON 으로 바꾼다. 모델이 시각을 사용자에게 그대로 옮길 수 있어 UTC 가 아니라 서비스 시간대로 적는다. */
@Component
public class ServiceTimeJson {
    private final ObjectMapper json;


    public ServiceTimeJson(ObjectMapper json, ServiceTimeProperties serviceTime) {
        this.json = json.rebuild().addModule(new SimpleModule("service-time").addSerializer(Instant.class, new InZone(serviceTime.zone()))).build();
    }


    public ObjectNode createObjectNode() {
        return json.createObjectNode();
    }


    public ObjectNode tree(Object value) {
        return json.valueToTree(value);
    }


    public String write(Object value) {
        return json.writeValueAsString(value);
    }


    /** 바깥 글이 섞일 수 있는 도구 결과다. {@code <external-data>} 로 감싼다. */
    public McpToolResult external(Record body) {
        return new McpToolResult(ExternalData.wrap(write(body)), false);
    }


    private static final class InZone extends StdSerializer<Instant> {
        private final ZoneId zone;


        private InZone(ZoneId zone) {
            super(Instant.class);
            this.zone = zone;
        }


        @Override
        public void serialize(Instant value, JsonGenerator generator, SerializationContext context) {
            generator.writeString(value.atZone(zone).toOffsetDateTime().toString());
        }
    }
}
