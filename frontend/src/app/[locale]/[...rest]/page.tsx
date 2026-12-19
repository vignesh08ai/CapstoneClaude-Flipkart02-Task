import { notFound } from "next/navigation";

// Any unknown path under a language renders the localised not-found page instead of a bare 404.
export default function CatchAll() {
  notFound();
}
