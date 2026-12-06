package com.bifos.assistant.shared.contract;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** 코드의 (메서드, 경로) 목록과 계약의 목록을 같은 모양으로 맞추고 차이를 구한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ContractPaths {

    private static final Pattern MULTI = Pattern.compile("\\{\\*[^}]*}");
    private static final Pattern VARIABLE = Pattern.compile("\\{[^}*]*}");


    /** 경로 변수 이름을 지우고 자리만 남긴다. 여러 조각을 받는 변수는 일반 변수와 다른 자리다. */
    static String normalize(String path) {
        return VARIABLE.matcher(MULTI.matcher(path).replaceAll("{**}")).replaceAll("{}");
    }


    /** Spring 쪽 키다. 여러 조각 변수 `{*x}` 를 그대로 받는다. */
    static String codeKey(String method, String pattern) {
        return method + " " + normalize(pattern);
    }


    /** 계약 쪽 키다. 매개변수에 `x-multi-segment: true` 가 있는 경로 변수는 여러 조각 자리로 본다. */
    static String contractKey(String method, String path, Operation operation) {
        String result = path;
        if (operation.getParameters() != null) {
            for (Parameter parameter : operation.getParameters()) {
                boolean multi = parameter.getExtensions() != null
                    && Boolean.TRUE.equals(parameter.getExtensions().get("x-multi-segment"));
                if ("path".equals(parameter.getIn()) && multi) {
                    result = result.replace("{" + parameter.getName() + "}", "{*" + parameter.getName() + "}");
                }
            }
        }
        return method + " " + normalize(result);
    }


    /** 코드에만 있는 키는 `code-only`, 계약에만 있는 키는 `contract-only` 로 앞에 붙여 돌려준다. */
    static Set<String> diff(Set<String> code, Set<String> contract) {
        Set<String> out = new TreeSet<>();
        for (String key : code) {
            if (!contract.contains(key)) {
                out.add("code-only " + key);
            }
        }
        for (String key : contract) {
            if (!code.contains(key)) {
                out.add("contract-only " + key);
            }
        }
        return out;
    }

}
