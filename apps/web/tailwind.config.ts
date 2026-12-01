import type { Config } from 'tailwindcss';

// Colours come from shared/design-tokens (CSS variables in src/app/tokens.css),
// so dark / light / high-contrast themes switch without rebuilding.
const v = (name: string) => `var(--pm-${name})`;

export default {
  content: ['./src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        canvas: v('bg-canvas'),
        surface1: v('bg-surface1'),
        surface2: v('bg-surface2'),
        line: v('border-subtle'),
        control: v('border-interactive'),
        focus: v('focus-ring'),
        fg: v('text-primary'),
        fg2: v('text-secondary'),
        muted: v('text-muted'),
        disabled: v('text-disabled'),
        income: v('income-text'),
        'income-fill': v('income-primary'),
        expense: v('expense-text'),
        'expense-fill': v('expense-primary'),
        warning: v('warning-text'),
        info: v('info-text'),
        transfer: v('transfer-primary'),
        estimate: v('estimate-primary'),
        brand: v('brand-primary'),
        'brand-2': v('brand-secondary'),
        accent: v('brand-accent'),
        'action-bg': v('action-primary-bg'),
        'action-fg': v('action-primary-fg'),
      },
      borderRadius: { card: '16px', control: '10px' },
      fontFamily: {
        sans: ['Inter', 'ui-sans-serif', 'system-ui', 'sans-serif'],
        mono: ['"JetBrains Mono"', 'ui-monospace', 'SFMono-Regular', 'Menlo', 'monospace'],
      },
      minHeight: { touch: '44px' },
      minWidth: { touch: '44px' },
    },
  },
  plugins: [],
} satisfies Config;
