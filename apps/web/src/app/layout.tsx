import type { Metadata, Viewport } from 'next';
import { getDictionary, getTheme } from '@/lib/i18n/server';
import { ServiceWorkerRegister } from '@/components/ServiceWorkerRegister';
import './globals.css';

export const metadata: Metadata = {
  title: { default: 'ProMoney', template: '%s · ProMoney' },
  description: 'Personal finance for Pakistan and beyond — accounts, cards, loans, budgets and savings in one private ledger.',
  applicationName: 'ProMoney',
  appleWebApp: { capable: true, title: 'ProMoney', statusBarStyle: 'black-translucent' },
  icons: { icon: '/icons/icon-192.png', apple: '/icons/apple-touch-icon.png' },
};

export const viewport: Viewport = {
  themeColor: '#0A0F1E',
  width: 'device-width',
  initialScale: 1,
  viewportFit: 'cover',
};

export default async function RootLayout({ children }: { children: React.ReactNode }) {
  const [{ locale }, theme] = await Promise.all([getDictionary(), getTheme()]);
  return (
    <html lang={locale} dir={locale === 'ur' ? 'rtl' : 'ltr'} data-theme={theme}>
      <head>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="" />
        <link
          rel="stylesheet"
          href="https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700&family=Noto+Nastaliq+Urdu:wght@400;600&display=swap"
        />
      </head>
      <body className="bg-canvas font-sans text-fg">
        {children}
        <ServiceWorkerRegister />
      </body>
    </html>
  );
}
