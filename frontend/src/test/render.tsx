import { render } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import type { ReactElement } from "react";
import en from "../../messages/en.json";
import hi from "../../messages/hi.json";
import type { AppLocale } from "@/i18n/routing";

export const messages = { en, hi } as const;

/** Renders a component the way the app does: inside the provider for the chosen language. */
export function renderWithIntl(ui: ReactElement, locale: AppLocale = "en") {
  return render(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="Asia/Kolkata">
      {ui}
    </NextIntlClientProvider>,
  );
}
