import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { cloudflareTest, readD1Migrations } from '@cloudflare/vitest-plugin';
import { defineConfig } from 'vitest/config';

const here = path.dirname(fileURLToPath(import.meta.url));

export default defineConfig(async () => {
    // Read in Node, applied inside the Workers runtime by test/setup.js.
    const migrations = await readD1Migrations(path.join(here, 'migrations'));
    return {
        plugins: [
            cloudflareTest({
                wrangler: { configPath: './wrangler.toml' },
                miniflare: {
                    bindings: {
                        TEST_MIGRATIONS: migrations,
                        // The tests make far more spaces in a day than the post box allows; the
                        // test of that limit passes its own value.
                        NEW_SPACES_PER_DAY: '1000000',
                    },
                },
            }),
        ],
        test: {
            setupFiles: ['./test/setup.js'],
        },
    };
});
