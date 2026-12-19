import type { routing } from "./src/i18n/routing";
import en from "./messages/en.json";

// Makes translation keys and locale names type-checked: a typo in t("Home.titel") fails the build.
declare module "next-intl" {
  interface AppConfig {
    Locale: (typeof routing.locales)[number];
    Messages: typeof en;
  }
}
