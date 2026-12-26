// 기본 플러그인의 오류다. 도구 결과와 진단 줄의 모양은 mcp-errors.ts 가 갖고, 여기는 플러그인이 던지는 예외를 하나로 맞춘다.
import { createErrorReport, type Diagnostic } from "../runtime/mcp-errors.ts";
import type { ReadFailure } from "../runtime/retry.ts";
import type { ConnectorManifest } from "./define.ts";

/** 선언한 코드로 끝난 실패다. 플러그인은 자기 코드 목록으로 좁힌 하위 클래스를 쓴다. */
export class ConnectorError<Code extends string = string> extends Error {
  /** 쓰기 요청을 보냈는데 서비스가 처리했는지 모르면 참이다. 도구가 읽기로 확인하고, 다시 보내지 않는다. */
  readonly outcomeUnknown: boolean;
  /** 모델이 다음 판단에 쓸 값이다. 도구 결과로 줄 수 있는 것만 넣는다. */
  readonly detail?: Record<string, unknown>;
  readonly retry?: ReadFailure;

  constructor(
    readonly code: Code,
    /** 표준 오류에만 남기는 칸이다. 모델에게 가지 않는다. */
    readonly diagnostic?: Diagnostic,
    extra: {
      outcomeUnknown?: boolean;
      detail?: Record<string, unknown>;
      retry?: ReadFailure;
    } = {},
  ) {
    super(code);
    this.outcomeUnknown = extra.outcomeUnknown ?? false;
    this.detail = extra.detail;
    this.retry = extra.retry;
  }
}

/** 오류 코드와 환경 변수의 접두어다. `google-calendar` 는 `GOOGLE_CALENDAR` 다. */
export const servicePrefix = (manifest: { id: string }) =>
  manifest.id.toUpperCase().replaceAll("-", "_");

/**
 * 플러그인 하나의 도구 결과와 진단 줄을 만든다.
 * `connection` 은 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드와, 그때 모델이 읽을 글이다.
 */
export function createConnectorReport<Code extends string>(
  manifest: ConnectorManifest,
  connection: { codes: readonly Code[]; message: string },
) {
  const service = servicePrefix(manifest);
  return {
    service,
    ...createErrorReport<ConnectorError>({
      service,
      ErrorType: ConnectorError,
      errorFields: (error) => ({ ...error.detail, ...error.retry }),
      connection: { manifest, ...connection },
    }),
  };
}
