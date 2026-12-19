import { createNavigation } from "next-intl/navigation";
import { routing } from "./routing";

/** Language-aware replacements for next/link and next/navigation. Always import these, not the Next ones. */
export const { Link, redirect, usePathname, useRouter, getPathname } =
  createNavigation(routing);
