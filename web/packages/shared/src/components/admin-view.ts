"use client";

import { usePathname } from "next/navigation";
import { createContext, useContext } from "react";

/** 역할이 `ADMIN` 인지다. 관리자 영역 안인지는 현재 경로로 판단한다. */
export const AdminContext = createContext(false);

/** 관리자 틀에서 그리는 주소다. 「개발 문서」 는 관리자만 열지만 주소는 `/dev-docs` 그대로다. */
const ADMIN_PATHS = ["/admin", "/dev-docs"];

export function isAdminArea(pathname: string): boolean {
  return ADMIN_PATHS.some(
    (path) => pathname === path || pathname.startsWith(`${path}/`),
  );
}

/** 관리자 전용 표시를 그릴지 정한다. 역할이 `ADMIN` 이어도 관리자 영역 밖에서는 거짓이다. */
export function useAdminView(): boolean {
  const isAdmin = useContext(AdminContext);
  return isAdminArea(usePathname()) && isAdmin;
}
