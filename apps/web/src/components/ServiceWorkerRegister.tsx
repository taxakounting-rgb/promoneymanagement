'use client';
import { useEffect } from 'react';

/** Registers the service worker that makes the app installable and shows an offline page. */
export function ServiceWorkerRegister() {
  useEffect(() => {
    if (process.env.NODE_ENV !== 'production' || !('serviceWorker' in navigator)) return;
    navigator.serviceWorker.register('/sw.js', { scope: '/' }).catch(() => {
      /* non-fatal: the site still works without offline support */
    });
  }, []);
  return null;
}
