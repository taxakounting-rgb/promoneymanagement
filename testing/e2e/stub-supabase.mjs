// Minimal stand-in for the Supabase HTTP API, just enough to drive the web
// signup → onboarding flow in a browser without a real project. It records the
// exact JSON body of rpc/complete_onboarding so the test can assert that amounts
// travel as exact decimal strings. NOT a Supabase emulator.
import http from 'node:http';

const port = Number(process.env.STUB_PORT ?? 54399);
const user = {
  id: '11111111-1111-4111-8111-111111111111', aud: 'authenticated', role: 'authenticated', email: 'ayesha@example.com',
  app_metadata: {}, user_metadata: { display_name: 'Ayesha Khan' }, created_at: new Date().toISOString(),
};
let completedAt = null;
const rpcBodies = [];

http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const { pathname } = new URL(req.url, 'http://stub');
    const json = (code, obj) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(obj)); };
    const single = (req.headers.accept ?? '').includes('vnd.pgrst.object');
    switch (pathname) {
      case '/auth/v1/user': return json(200, user);
      case '/rest/v1/profiles': {
        const p = { display_name: 'Ayesha Khan', default_currency: 'PKR', timezone: 'Asia/Karachi', onboarding_completed_at: completedAt, email_verified_at: null, version: 1 };
        return json(200, single ? p : [p]);
      }
      case '/rest/v1/user_settings': {
        const s = { id: 's1', reporting_currency: 'PKR', version: 1 };
        return json(200, single ? s : [s]);
      }
      case '/rest/v1/currencies':
        return json(200, [['PKR', 2, 0], ['USD', 2, 2], ['AED', 2, 2], ['JPY', 0, 0], ['KWD', 3, 3]]
          .map(([code, minor_units, display_decimals]) => ({ code, minor_units, display_decimals })));
      case '/rest/v1/rpc/complete_onboarding':
        rpcBodies.push(JSON.parse(body));
        completedAt = new Date().toISOString();
        return json(200, { already_completed: false });
      case '/__rpc_bodies': return json(200, rpcBodies);
      default: return json(200, []);
    }
  });
}).listen(port, () => console.log(`stub supabase on :${port}`));
