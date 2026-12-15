"use client";

import { RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { LoginField } from "@/lib/handoff-login";
import type { LoginCaptcha, LoginCodeRequest } from "@/lib/handoff-login-steps";
import { LARGE_OUTLINE } from "./login-card-parts";
import type { useLoginCard } from "./use-login-card";

type Login = ReturnType<typeof useLoginCard>;

/*
 * 로그인 카드가 2단계 인증, 보안 질문, 그림 글자 화면에서 칸과 함께 보이는 부품이다. 질문 글과 그림은 사이트 화면의 것이라 글자와 그림 그대로
 * 그린다. 단추는 서버가 준 번호만 `action` 으로 보내고, 서버가 같은 문서의 같은 단추일 때만 누른다. 계약은
 * docs/features/browser/in-chat-login/design.md 의 「PR8b 카드가 받는 단계 넓히기」 가 갖는다.
 */

/** 제출한 요청 안에서만 쓰고 저장하지 않는 칸이다(설계 DECISION51). */
const ONE_TIME: readonly LoginField[] = ["code", "answer", "captcha"];

/** 인증번호, 보안 질문의 답, 그림 글자만 넣는 칸인가. 그러면 제출 단추가 「확인」 이다. */
export function isOneTimeOnly(fields: LoginField[]): boolean {
  return fields.length > 0 && fields.every((field) => ONE_TIME.includes(field));
}

/** 칸 위에 함께 보이는 것이다. 보안 질문의 답 칸 위에는 질문 글을, 그림 글자 칸 위에는 그림과 "다른 그림" 을 보인다. */
export function StepHead({
  login,
  field,
}: {
  login: Login;
  field: LoginField;
}) {
  const { question, captcha } = login.state ?? {};
  if (field === "answer" && question)
    return <LoginQuestion question={question} />;
  if (field !== "captcha" || !captcha) return null;
  return (
    <LoginCaptchaPicture
      captcha={captcha}
      busy={login.sending}
      onRefresh={login.pressApproval}
    />
  );
}

/** 칸 아래의 인증번호 요청 단추와, 한 번 쓰는 값만 넣는 칸의 안내다. */
export function StepFoot({
  login,
  fields,
  requests,
}: {
  login: Login;
  fields: LoginField[];
  requests: LoginCodeRequest[];
}) {
  return (
    <>
      {requests.length > 0 ? (
        <LoginCodeRequests
          requests={requests}
          busy={login.sending}
          onPress={login.pressApproval}
        />
      ) : null}
      {isOneTimeOnly(fields) ? (
        <p className="text-sm text-muted-foreground">
          {fields.includes("code")
            ? "인증번호는 이번 한 번만 쓰고 저장하지 않아요."
            : "넣은 값은 이번 한 번만 쓰고 저장하지 않아요."}
        </p>
      ) : null}
    </>
  );
}

/** 보안 질문의 질문 글이다. */
function LoginQuestion({ question }: { question: string }) {
  return (
    <p
      data-testid="login-card-question"
      className="rounded-xl bg-muted px-3 py-2.5 text-base font-semibold break-words"
    >
      {question}
    </p>
  );
}

/**
 * 그림 글자 보안문자의 그림과 "다른 그림" 단추다. 그림은 서버가 잘라 보낸 PNG data URL 만 그린다(응답 검사가 다른 주소를 거절한다).
 */
function LoginCaptchaPicture({
  captcha,
  busy,
  onRefresh,
}: {
  captcha: LoginCaptcha;
  busy: boolean;
  onRefresh: (id: string) => void;
}) {
  const refresh = captcha.refresh;
  return (
    <div className="space-y-2">
      {/* 그림과 그 안의 물음이 한 번에 보이게 카드 폭에 맞춰 원래 비율로 그린다. 안쪽 스크롤을 두지 않는다 */}
      {/* eslint-disable-next-line @next/next/no-img-element -- 서버가 잘라 보낸 data URL 그림이라 이미지 최적화를 거치지 않는다 */}
      <img
        data-testid="login-card-captcha"
        src={captcha.image}
        alt="화면의 보안문자 그림"
        className="block h-auto max-h-[60vh] w-full rounded-lg border border-border bg-white object-contain"
      />
      {refresh ? (
        <Button
          type="button"
          variant="outline"
          className="h-10 rounded-lg px-3"
          disabled={busy}
          onClick={() => onRefresh(refresh)}
        >
          <RefreshCw aria-hidden="true" className="size-4" />
          다른 그림
        </Button>
      ) : null}
    </div>
  );
}

/** 2단계 인증의 인증번호 요청 단추다. 서버가 이미 누른 단추는 "다시 보내기" 로 보인다. */
function LoginCodeRequests({
  requests,
  busy,
  onPress,
}: {
  requests: LoginCodeRequest[];
  busy: boolean;
  onPress: (id: string) => void;
}) {
  return (
    <div data-testid="login-card-code-requests" className="space-y-2">
      {requests.map((request) => (
        <Button
          key={request.id}
          type="button"
          variant="outline"
          className={LARGE_OUTLINE}
          disabled={busy}
          onClick={() => onPress(request.id)}
        >
          {request.resend ? "다시 보내기" : request.label}
        </Button>
      ))}
    </div>
  );
}
