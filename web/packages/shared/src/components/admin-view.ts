"use client";

import { usePathname } from "next/navigation";
import { createContext, useContext } from "react";

/** 역할이 `ADMIN` 인지다. 관리자 영역 안인지는 현재 경로로 판단한다. */
export const AdminContext = createContext(false);

/** 관리자 틀에서 그리는 주소인지 본다. */
export function isAdminArea(pathname: string): boolean {
  return pathname === "/admin" || pathname.startsWith("/admin/");
}

/** 관리자 전용 표시를 그릴지 정한다. 역할이 `ADMIN` 이어도 관리자 영역 밖에서는 거짓이다. */
export function useAdminView(): boolean {
  const isAdmin = useContext(AdminContext);
  return isAdminArea(usePathname()) && isAdmin;
}
