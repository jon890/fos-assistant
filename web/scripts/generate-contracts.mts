import { randomUUID } from "node:crypto";
import { mkdir, readFile, rename, rm, writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { bundle, createConfig } from "@redocly/openapi-core";
import openapiTS, { astToString, type OpenAPI3 } from "openapi-typescript";

const entry = resolve(
  process.env.CONTRACTS_DIR ?? "../contracts",
  "control-plane/openapi.yaml",
);
const output = new URL("../src/lib/contracts/generated/", import.meta.url);
const sharedOutput = new URL(
  "../packages/shared/build/contracts/",
  import.meta.url,
);
const header = "// OpenAPI 계약에서 만든 파일이다. 직접 고치지 않는다.\n";
const methods = [
  "get",
  "put",
  "post",
  "delete",
  "options",
  "head",
  "patch",
  "trace",
] as const;
const schemasPrefix = "#/components/schemas/";

async function writeGenerated(directory: URL, name: string, source: string) {
  const target = new URL(name, directory);
  const current = await readFile(target, "utf8").catch(
    (error: NodeJS.ErrnoException) => {
      if (error.code !== "ENOENT") throw error;
    },
  );
  if (current === source) return;

  const temporary = new URL(`.${name}.${randomUUID()}.tmp`, directory);
  try {
    await writeFile(temporary, source);
    await rename(temporary, target);
  } finally {
    await rm(temporary, { force: true });
  }
}

function sseEvents(api: OpenAPI3): string {
  const entries: string[] = [];
  for (const [path, item] of Object.entries(api.paths ?? {})) {
    if ("$ref" in item) throw new Error(`경로 참조를 풀지 못했다. ${path}`);
    for (const method of methods) {
      const key = `${method.toUpperCase()} ${path}`;
      const operation = item[method];
      if (!operation) continue;
      if ("$ref" in operation)
        throw new Error(`연산 참조를 풀지 못했다. ${key}`);
      const variants: string[] = [];
      for (const response of Object.values(operation.responses ?? {})) {
        const resolved =
          "$ref" in response
            ? api.components?.responses?.[
                response.$ref.replace("#/components/responses/", "")
              ]
            : response;
        const stream =
          resolved && "content" in resolved
            ? resolved.content?.["text/event-stream"]
            : undefined;
        if (!stream) continue;
        const extension = stream["x-sse-events"];
        // 중계 스트림의 이벤트는 원격 서비스가 정한다.
        if (extension === undefined) continue;
        const by: unknown = extension?.by;
        const schemas: unknown = extension?.schemas;
        if (
          (by !== "body-type" && by !== "event-name") ||
          !schemas ||
          typeof schemas !== "object" ||
          Object.keys(schemas).length === 0
        ) {
          throw new Error(`x-sse-events 계약을 읽지 못했다. ${key}`);
        }
        for (const [event, schema] of Object.entries(schemas)) {
          const ref: unknown = schema?.$ref;
          if (typeof ref !== "string" || !ref.startsWith(schemasPrefix)) {
            throw new Error(`SSE 스키마 참조가 올바르지 않다. ${key} ${event}`);
          }
          const name = ref
            .slice(schemasPrefix.length)
            .replaceAll("~1", "/")
            .replaceAll("~0", "~");
          if (!Object.hasOwn(api.components?.schemas ?? {}, name)) {
            throw new Error(`SSE 스키마를 찾지 못했다. ${key} ${name}`);
          }
          variants.push(
            `    | { readonly by: "${by}"; readonly event: ${JSON.stringify(event)}; readonly data: components["schemas"][${JSON.stringify(name)}] }`,
          );
        }
      }
      if (variants.length > 0) {
        entries.push(
          `  readonly ${JSON.stringify(key)}:\n${variants.join("\n")};`,
        );
      }
    }
  }
  return `import type { components } from "./control-plane";\n\nexport type SseEvents = {\n${entries.join("\n")}\n};\n`;
}

const { bundle: document, problems } = await bundle({
  ref: entry,
  config: await createConfig({}),
});
if (problems.length > 0) {
  throw new Error(problems.map(({ message }) => message).join("\n"));
}
const api = document.parsed as OpenAPI3;
const codes = api.components?.schemas?.ErrorCode?.enum;
if (!codes?.length || !codes.every((code) => typeof code === "string")) {
  throw new Error("ErrorCode 값 목록을 읽지 못했다.");
}
const events = sseEvents(api);
const types = astToString(await openapiTS(api, { immutable: true }));
await Promise.all([
  mkdir(output, { recursive: true }),
  mkdir(sharedOutput, { recursive: true }),
]);
await writeGenerated(sharedOutput, "control-plane.ts", header + types);
await Promise.all([
  writeGenerated(
    output,
    "control-plane.ts",
    `${header}export type * from "@fos/shared/contracts/control-plane";\n`,
  ),
  writeGenerated(
    output,
    "error-codes.ts",
    `${header}export const ERROR_CODES = ${JSON.stringify(codes, null, 2)} as const;\n`,
  ),
  writeGenerated(output, "sse-events.ts", header + events),
]);
