import { createApp } from './app.ts';

const password = process.env.APP_PASSWORD ?? '';
if (password.length < 8) {
  console.error('Set the APP_PASSWORD environment variable (at least 8 characters).');
  process.exit(1);
}

const port = Number(process.env.PORT ?? 3000);
const { server, close } = createApp({ dataDir: process.env.DATA_DIR ?? './data', password });

server.listen(port, () => console.log(`Northstar Lists listening on port ${port}.`));

for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => {
    close();
    process.exit(0);
  });
}
