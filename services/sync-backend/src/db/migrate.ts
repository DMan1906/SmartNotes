import 'dotenv/config';
import { loadConfig } from '../config.js';
import { createPool, runMigrations } from './pool.js';

async function main(): Promise<void> {
  const config = loadConfig();
  const pool = createPool(config.DATABASE_URL);
  try {
    const applied = await runMigrations(pool);
    if (applied.length === 0) {
      console.log('[db:migrate] Database schema is already up to date.');
    } else {
      console.log(`[db:migrate] Applied migrations: ${applied.join(', ')}`);
    }
  } finally {
    await pool.end();
  }
}

main().catch((err) => {
  console.error('[db:migrate] Failed:', err);
  process.exit(1);
});
