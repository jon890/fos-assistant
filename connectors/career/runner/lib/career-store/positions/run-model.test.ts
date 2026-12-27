import { describe, expect, test } from "bun:test";
import {
  parseRunModel,
  resolveRunModel,
  sameStoredRunModel,
  UNKNOWN_RUN_MODEL_LABEL,
} from "./run-model.ts";

describe("실행 모델 인자", () => {
  test("인자만 보고, 비었거나 바꾸지 않은 값은 빈 문자열로 이어 간다", () => {
    expect(resolveRunModel(undefined)).toBe("");
    expect(resolveRunModel("")).toBe("");
    expect(resolveRunModel("$FOS_RUN_MODEL")).toBe("");
    expect(resolveRunModel('"$FOS_RUN_MODEL"')).toBe("");
    expect(resolveRunModel("HIGH:Sonnet 4.5")).toBe("HIGH:Sonnet 4.5");
    expect(resolveRunModel("HIGH:vendor/model")).toBe("HIGH:vendor/model");
  });
});

describe("실행 모델 저장 값", () => {
  test("빈 값은 기록 없음이고, 단계만 있으면 이름은 비워 둔다", () => {
    expect(parseRunModel("")).toEqual({
      model: UNKNOWN_RUN_MODEL_LABEL,
      tier: null,
    });
    expect(parseRunModel("HIGH:Sonnet 4.5")).toEqual({
      model: "Sonnet 4.5",
      tier: "HIGH",
    });
    expect(parseRunModel("HIGH:")).toEqual({ model: "", tier: "HIGH" });
    expect(parseRunModel("HIGH: Sonnet")).toEqual({
      model: " Sonnet",
      tier: "HIGH",
    });
    expect(parseRunModel("기록된 이름")).toEqual({
      model: "기록된 이름",
      tier: null,
    });
    expect(parseRunModel(" HIGH:Sonnet: extra")).toEqual({
      model: "Sonnet: extra",
      tier: "HIGH",
    });
    expect(
      sameStoredRunModel(parseRunModel(""), {
        model: UNKNOWN_RUN_MODEL_LABEL,
        tier: null,
      }),
    ).toBe(true);
    expect(
      sameStoredRunModel(parseRunModel(""), parseRunModel("HIGH:")),
    ).toBe(false);
  });
});
