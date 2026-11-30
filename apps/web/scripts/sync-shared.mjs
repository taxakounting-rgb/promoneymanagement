// Copies shared assets into the web app so Vercel (root = apps/web) can build
// without reaching outside this folder. Run after changing shared/.
//   npm run sync-shared
import { copyFileSync } from 'node:fs';
const root = new URL('../../../', import.meta.url);
const web = new URL('../', import.meta.url);
const pairs = [
  ['shared/design-tokens/dist/tokens.css', 'src/app/tokens.css'],
  ['shared/financial-specs/reference/decimal.ts', 'src/lib/money/decimal.ts'],
];
for (const [from, to] of pairs) {
  copyFileSync(new URL(from, root), new URL(to, web));
  console.log(`synced ${from} -> apps/web/${to}`);
}
