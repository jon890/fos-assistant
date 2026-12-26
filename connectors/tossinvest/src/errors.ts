import {
  createErrorReport,
  type Diagnostic,
} from "../../core/runtime/mcp-errors.ts";

export type UpstreamError = { code: string; message: string; data?: object };

export class TossinvestError extends Error {
  constructor(
    readonly code: string,
    readonly diagnostic?: Diagnostic,
    readonly upstream?: UpstreamError,
  ) {
    super(code);
  }
}

export const { guard, logStartFailure } = createErrorReport({
  service: "TOSSINVEST",
  ErrorType: TossinvestError,
  errorFields: (error) => ({ upstream: error.upstream }),
  structuredContent: true,
});
