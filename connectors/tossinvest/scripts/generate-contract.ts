import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import type { ContractSchema } from "../src/api-contract-generated.ts";
import {
  OFFICIAL_OPENAPI_URL,
  OFFICIAL_OPENAPI_VERSION,
} from "./official-openapi.ts";

/** 공개 원문 fixture에서 계약 자료만 재생성한다. 파싱·등록 구현은 생성 범위 밖이다. */
const fixture = readFileSync(OFFICIAL_OPENAPI_URL);
/** fixture 원문 가운데 이 스크립트가 읽는 칸만 적는다. */
type RawParameter = {
  $ref?: string;
  name: string;
  in: string;
  required?: boolean;
  schema: unknown;
};
type RawContent = Record<string, { schema?: unknown }>;
type RawOperation = {
  operationId?: string;
  description: string;
  parameters?: RawParameter[];
  requestBody?: { content?: RawContent };
  responses: Record<string, { content?: RawContent }>;
};
const canonical: {
  paths: Record<string, Record<string, RawOperation>>;
  components: {
    parameters: Record<string, RawParameter>;
    schemas: Record<string, ContractSchema>;
  };
} = JSON.parse(fixture.toString());
const sourceFile = new URL("../src/api-contract-generated.ts", import.meta.url);
const before = readFileSync(sourceFile, "utf8");
const start = "// CONTRACT-GENERATED:START";
const end = "// CONTRACT-GENERATED:END";
const generatedRegion =
  /\/\/ CONTRACT-GENERATED:START[\s\S]*?\/\/ CONTRACT-GENERATED:END/;
if (
  before.split(start).length !== 2 ||
  before.split(end).length !== 2 ||
  !generatedRegion.test(before)
) {
  throw new Error("TOSSINVEST_CONTRACT_MARKERS_INVALID");
}
const keys = new Set([
  "$ref",
  "type",
  "format",
  "properties",
  "required",
  "items",
  "allOf",
  "oneOf",
  "anyOf",
  "nullable",
  "minimum",
  "maximum",
  "maxLength",
  "pattern",
  "enum",
  "default",
]);
function descriptor(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(descriptor);
  if (!value || typeof value !== "object") return value;
  return Object.fromEntries(
    Object.entries(value)
      .filter(([key]) => keys.has(key))
      .map(([key, child]) => [
        key,
        key === "properties"
          ? Object.fromEntries(
              Object.entries(child as object).map(([name, schema]) => [
                name,
                descriptor(schema),
              ]),
            )
          : descriptor(child),
      ]),
  );
}
function typeOf(schema: ContractSchema): string {
  if (schema.$ref) return schema.$ref.split("/").pop()!;
  for (const [branches, separator] of [
    [schema.allOf, " & "],
    [schema.oneOf, " | "],
    [schema.anyOf, " | "],
  ] as const) {
    if (branches)
      return `(${branches.map(typeOf).join(separator)})${schema.nullable ? " | null" : ""}`;
  }
  if (Array.isArray(schema.type))
    return schema.type.map((type) => typeOf({ ...schema, type })).join(" | ");
  if (schema.type === "object" && !schema.properties)
    return "Record<string, unknown>";
  if (schema.properties)
    return `{ ${Object.entries(schema.properties)
      .map(
        ([name, child]) =>
          `${JSON.stringify(name)}${schema.required?.includes(name) ? "" : "?"}: ${typeOf(child)}`,
      )
      .join("; ")} }`;
  if (schema.type === "array") return `(${typeOf(schema.items!)})[]`;
  if (schema.type === "integer")
    return schema.format === "int64" ? "number | string" : "number";
  return (
    (
      {
        string: "string",
        number: "number",
        boolean: "boolean",
        null: "null",
      } as Record<string, string>
    )[String(schema.type)] ?? "unknown"
  );
}
const lines = [
  "// CONTRACT-GENERATED:START",
  `// 공식 canonical JSON ${OFFICIAL_OPENAPI_VERSION}에서 추출한 계약이다. 등록 여부와 계약 존재를 구분한다.`,
  'export const CONTRACT_SOURCE = "https://openapi.tossinvest.com/openapi-docs/latest/openapi.json";',
  `export const CONTRACT_SHA256 = ${JSON.stringify(createHash("sha256").update(fixture).digest("hex"))};`,
  "export interface ContractSchema { $ref?: string; type?: string | readonly string[]; format?: string; properties?: Record<string, ContractSchema>; required?: readonly string[]; items?: ContractSchema; allOf?: readonly ContractSchema[]; oneOf?: readonly ContractSchema[]; anyOf?: readonly ContractSchema[]; additionalProperties?: unknown; nullable?: boolean; minimum?: number; maximum?: number; maxLength?: number; pattern?: string; enum?: readonly unknown[]; description?: string; default?: unknown }",
  "export interface Parameter { name: string; in: string; required: boolean; schema: ContractSchema }",
  "export interface Operation { id: string; method: string; path: string; group: string; input: { parameters: Parameter[]; body: Record<string, ContractSchema> }; responses: Record<string, ContractSchema> }",
  "export const OPERATIONS: readonly Operation[] = [",
];
for (const [path, methods] of Object.entries(canonical.paths)) {
  for (const [method, operation] of Object.entries(methods)) {
    if (!operation.operationId) continue;
    const parameters = (operation.parameters ?? []).map((parameter) => {
      const resolved = parameter.$ref
        ? canonical.components.parameters[parameter.$ref.split("/").pop()!]!
        : parameter;
      return {
        name: resolved.name,
        in: resolved.in,
        required: resolved.required ?? false,
        schema: descriptor(resolved.schema),
      };
    });
    const body = Object.fromEntries(
      Object.entries(operation.requestBody?.content ?? {}).map(
        ([contentType, content]) => [contentType, descriptor(content.schema)],
      ),
    );
    const responses = Object.fromEntries(
      Object.entries(operation.responses).map(([status, response]) => [
        status,
        descriptor(response.content?.["application/json"]?.schema ?? {}),
      ]),
    );
    lines.push(
      `  ${JSON.stringify({ id: operation.operationId, method: method.toUpperCase(), path, group: /Rate Limits Group[^`]*`([^`]+)/.exec(operation.description)![1], input: { parameters, body }, responses })},`,
    );
  }
}
lines.push("];", "export const SCHEMAS: Record<string, ContractSchema> = {");
for (const [name, schema] of Object.entries(canonical.components.schemas))
  lines.push(
    `  ${JSON.stringify(name)}: ${JSON.stringify(descriptor(schema))},`,
  );
lines.push("};", "");
for (const [name, schema] of Object.entries(canonical.components.schemas)) {
  // Account의 MCP 출력 descriptor는 순번을 항상 문자열로 바꾼다.
  const output =
    name === "Account"
      ? {
          ...schema,
          properties: {
            ...schema.properties,
            accountSeq: { type: "string" },
          },
        }
      : schema;
  lines.push(`export type ${name} = ${typeOf(output)};`);
}
lines.push("// CONTRACT-GENERATED:END");
const generated = lines.join("\n");
const after = before.replace(generatedRegion, () => generated);
if (process.argv.includes("--check")) {
  if (before !== after) throw new Error("TOSSINVEST_CONTRACT_OUTDATED");
} else writeFileSync(sourceFile, after);
