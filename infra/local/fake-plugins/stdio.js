// 로컬 확인용 가짜 플러그인이 함께 쓰는 stdio MCP 서버다. 의존성 없이 도구 목록과 도구 호출만 답한다.
import { createInterface } from "node:readline";

/** 도구의 설명은 assistant.json 의 선언(declared)에서, 인자의 모양은 inputs 에서 읽는다. */
export async function serve(name, tools, inputs, declared) {
  const call = ({ name: tool, arguments: args = {} }) => {
    let result;
    let isError = false;
    try {
      if (!Object.hasOwn(tools, tool))
        throw { code: "NOT_FOUND", message: "없는 도구입니다." };
      result = tools[tool](args);
    } catch (error) {
      isError = true;
      result = {
        code: error.code ?? "INTERNAL_ERROR",
        message: error.message ?? "실패했습니다.",
        details: {},
      };
    }
    return {
      content: [{ type: "text", text: JSON.stringify(result) }],
      isError,
    };
  };
  const answers = {
    initialize: ({ protocolVersion }) => ({
      protocolVersion,
      capabilities: { tools: {} },
      serverInfo: { name, version: "0.0.0-local" },
    }),
    ping: () => ({}),
    "tools/list": () => ({
      tools: Object.keys(tools).map((tool) => ({
        name: tool,
        description: declared[tool].description,
        inputSchema: { type: "object", properties: {}, ...inputs[tool] },
        annotations: { readOnlyHint: declared[tool].risk === "READ" },
      })),
    }),
    "tools/call": call,
  };
  for await (const line of createInterface({ input: process.stdin })) {
    if (!line.trim()) continue;
    const { id, method, params } = JSON.parse(line);
    if (id === undefined) continue;
    const reply = Object.hasOwn(answers, method)
      ? { result: answers[method](params) }
      : { error: { code: -32601, message: "없는 메서드" } };
    process.stdout.write(
      JSON.stringify({ jsonrpc: "2.0", id, ...reply }) + "\n",
    );
  }
}
