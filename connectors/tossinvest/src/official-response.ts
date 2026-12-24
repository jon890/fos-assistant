import { SCHEMAS, type ContractSchema } from "./api-contract.ts";
import { TossinvestError } from "./errors.ts";

/**
 * 공식 계약에서 쓰지 않는 응답 구조다. 모델에게는 선언된 `TOSSINVEST_UNAVAILABLE` 로 가고,
 * 어느 단계에서 막혔는지는 진단 줄의 `response_schema` 로 남는다. 응답 원문은 싣지 않는다.
 */
const unsupported = (): never => {
  throw new TossinvestError("TOSSINVEST_UNAVAILABLE", {
    stage: "response_schema",
  });
};

/** allOf의 알려진 필드를 먼저 합쳐 설명 전용 result를 구체화한다. */
function objectProperties(
  schema: ContractSchema | undefined,
): Record<string, ContractSchema> {
  if (!schema || schema.oneOf || schema.anyOf || schema.additionalProperties)
    return unsupported();
  if (schema.$ref)
    return objectProperties(SCHEMAS[schema.$ref.split("/").pop()!]);
  if (!schema.properties && !schema.allOf) return unsupported();
  const properties: Record<string, ContractSchema> = { ...schema.properties };
  for (const branch of schema.allOf ?? []) {
    for (const [key, child] of Object.entries(objectProperties(branch))) {
      // 설명 전용 placeholder는 구체 정의와 합친 뒤에만 투영한다.
      properties[key] = { ...properties[key], ...child };
    }
  }
  return properties;
}

/** 검증된 응답에서 공식 필드만 남긴다. null·부재·문자열과 배열 순서는 보존한다. */
export function officialFields(
  value: unknown,
  schema: ContractSchema | undefined,
): unknown {
  if (value === null) return null;
  if (!schema || schema.anyOf || schema.additionalProperties)
    return unsupported();
  if (schema.oneOf) {
    const branches = schema.oneOf;
    // 공식 통계의 ref와 null 두 분기만 지원한다. 일반 union을 추론하지 않는다.
    const reference = branches.find((branch) => branch.$ref);
    const nullable = branches.find((branch) => branch.type === "null");
    if (
      branches.length !== 2 ||
      !reference ||
      !nullable ||
      Object.keys(reference).length !== 1 ||
      Object.keys(nullable).length !== 1
    )
      return unsupported();
    return officialFields(value, reference);
  }
  if (schema.$ref)
    return officialFields(value, SCHEMAS[schema.$ref.split("/").pop()!]);
  if (schema.allOf) {
    // 설명을 달려고 기본형 하나를 감싼 allOf(예: Transaction.currency)는 그 기본형으로 읽는다.
    const [only] = schema.allOf;
    if (schema.allOf.length === 1 && only?.$ref && !schema.properties) {
      const target = SCHEMAS[only.$ref.split("/").pop()!];
      if (target && !target.properties && !target.allOf)
        return officialFields(value, target);
    }
    return officialFields(value, { properties: objectProperties(schema) });
  }
  if (Array.isArray(value))
    return value.map((entry) => officialFields(entry, schema.items));
  if (schema.properties) {
    if (value === undefined) return unsupported();
    const source: object = Object(value);
    return Object.fromEntries(
      Object.entries(schema.properties)
        .filter(([key]) => Object.hasOwn(source, key))
        .map(([key, child]) => [
          key,
          officialFields(Reflect.get(source, key), child),
        ]),
    );
  }
  // 현재 공식 계약에서 쓰지 않는 객체 구조는 원문 대신 전체 오류로 막는다.
  if (typeof value === "object") return unsupported();
  return value;
}
