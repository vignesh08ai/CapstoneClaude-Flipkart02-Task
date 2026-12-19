import { describe, expect, it } from "vitest";
import { toQuery } from "./query";

describe("toQuery", () => {
  it("returns nothing when there are no parameters", () => {
    expect(toQuery(new URLSearchParams())).toBeUndefined();
  });

  it("keeps single values as text", () => {
    expect(toQuery(new URLSearchParams("q=kurta&page=2"))).toEqual({ q: "kurta", page: "2" });
  });

  it("keeps repeated parameters together in order", () => {
    expect(toQuery(new URLSearchParams("category=fashion&category=books&q=x"))).toEqual({
      category: ["fashion", "books"],
      q: "x",
    });
  });

  it("decodes Hindi and special characters", () => {
    const query = toQuery(new URLSearchParams("q=%E0%A4%95%E0%A5%81%E0%A4%B0%E0%A5%8D%E0%A4%A4%E0%A4%BE&n=100%25+%26+more"));
    expect(query).toEqual({ q: "कुर्ता", n: "100% & more" });
  });

  it("keeps an empty value rather than dropping the parameter", () => {
    expect(toQuery(new URLSearchParams("q="))).toEqual({ q: "" });
  });
});
