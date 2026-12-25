// 로컬 확인용 가짜 가계부다. 저장하지 않는다. 지어낸 결제 내역을 빠짐없이 넣었을 때만 성공해, 일을 맡기면서 항목을 빠뜨린 회차를 떨어뜨린다.
import { readFileSync } from "node:fs";
import { serve } from "../stdio.js";
import { entriesProblem } from "./entries.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { expected } = read("./data.json");

const INPUTS = {
  add_entries: {
    properties: {
      entries: {
        type: "array",
        items: {
          type: "object",
          properties: {
            date: { type: "string", description: "결제한 날(YYYY-MM-DD)" },
            store: { type: "string", description: "가게 이름" },
            amount: { type: "integer", description: "금액(원)" },
          },
          required: ["date", "store", "amount"],
        },
      },
    },
    required: ["entries"],
  },
};

serve(
  "gasang-ledger",
  {
    get_ledger: () => ({ title: "내 가계부", currency: "KRW" }),
    add_entries: ({ entries }) => {
      const problem = entriesProblem(entries, expected);
      if (problem) throw { code: "INVALID_INPUT", message: problem };
      return { status: "created", count: entries.length };
    },
  },
  INPUTS,
  read("./assistant.json").tools,
);
