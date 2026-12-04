import type { Config } from "tailwindcss";

// Colors come from CSS variables (app/globals.css) so light and dark are each chosen, not flipped.
const v = (name: string) => `var(--${name})`;

export default {
  content: ["./app/**/*.{ts,tsx}", "./components/**/*.{ts,tsx}"],
  darkMode: "media",
  theme: {
    extend: {
      colors: {
        surface: { 1: v("surface-1"), 2: v("surface-2") },
        ink: { DEFAULT: v("text-primary"), muted: v("text-secondary") },
        line: v("border"),
        accent: v("accent"),
        good: v("status-good"),
        warning: v("status-warning"),
        serious: v("status-serious"),
        critical: v("status-critical"),
      },
      fontFamily: { mono: ["ui-monospace", "SFMono-Regular", "Menlo", "monospace"] },
    },
  },
  plugins: [],
} satisfies Config;
