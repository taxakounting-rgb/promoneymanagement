import type { Config } from 'tailwindcss';

// ProMoney admin palette: deep navy surfaces, the logo blue for actions.
export default {
  content: ['./src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        canvas: '#0A1022',
        surface1: '#111A33',
        surface2: '#18233F',
        line: '#24314F',
        control: '#33446A',
        fg: '#E8EEFB',
        fg2: '#AEBBD6',
        muted: '#7D8BA8',
        brand: '#2F6BFF',
        'brand-dark': '#0047E0',
        good: '#22C38E',
        warn: '#F5B23D',
        bad: '#F26B6B',
      },
      borderRadius: { card: '14px', control: '9px' },
      fontFamily: { sans: ['Inter', 'ui-sans-serif', 'system-ui', 'sans-serif'] },
    },
  },
  plugins: [],
} satisfies Config;
