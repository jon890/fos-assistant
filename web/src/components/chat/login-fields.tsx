"use client";

import type { LoginField } from "@/lib/handoff-login";
import { LoginInput, PasswordInput } from "./login-card-parts";

/* 로그인 카드의 칸 이름표와 칸이다. 카드와 휴대폰 전체 화면 입력창이 같은 칸을 쓴다. */

export const FIELD_LABEL: Record<LoginField, string> = {
  username: "아이디",
  password: "비밀번호",
  code: "인증번호",
  answer: "답",
  captcha: "답",
};

const FIELD_INPUT: Record<
  LoginField,
  { autoComplete: string; inputMode?: "numeric"; placeholder?: string }
> = {
  username: { autoComplete: "username", placeholder: "아이디, 이메일, 휴대폰 번호" },
  password: { autoComplete: "current-password", placeholder: "비밀번호" },
  code: { autoComplete: "one-time-code", inputMode: "numeric" },
  answer: { autoComplete: "off", placeholder: "답" },
  captcha: { autoComplete: "off", placeholder: "답" },
};

/** 칸 하나다. 비밀번호와 보안 질문의 답은 「보기」 가 있는 가린 칸, 인증번호는 큰 칸 하나다(스펙 DECISION95). */
export function FieldInput({
  id,
  field,
  value,
  readOnly,
  onChange,
  onOpen,
}: {
  id: string;
  field: LoginField;
  value: string;
  readOnly: boolean;
  onChange: (value: string) => void;
  /** 있으면 이 칸은 휴대폰 입력창을 여는 자리다. 글자를 받지 않고 누르면 입력창을 연다 */
  onOpen?: () => void;
}) {
  const common = {
    id,
    name: field,
    value,
    readOnly: readOnly || onOpen !== undefined,
    onClick: onOpen,
    ...FIELD_INPUT[field],
    onChange: (event: { target: { value: string } }) =>
      onChange(event.target.value),
  };
  if (field === "password" || field === "answer")
    return <PasswordInput {...common} />;
  if (field === "code")
    return (
      <LoginInput
        {...common}
        type="text"
        className="h-15 text-center text-2xl font-bold tracking-widest md:text-2xl"
      />
    );
  return <LoginInput {...common} type="text" />;
}
