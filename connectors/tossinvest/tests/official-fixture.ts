import { readFileSync } from "node:fs";
import { OFFICIAL_OPENAPI_URL } from "../scripts/official-openapi.ts";

/** 저장소가 고정한 공식 OpenAPI 원문을 한 번 읽어 테스트가 함께 쓴다. */
export const official: any = JSON.parse(
  readFileSync(OFFICIAL_OPENAPI_URL, "utf8"),
);
