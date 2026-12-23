// Makes the toolbar and store icons (16, 32, 48, 128 px) from the app's logo with FFmpeg:
// the round launcher icon's look (app/src/main/res/mipmap-*/ic_launcher_round.png: a circle
// cut from the logo), drawn from the logo's 1024 px PNG so the small sizes stay sharp.
//
//   node scripts/icons.mjs        (writes src/icons/icon-<size>.png; they are checked in)

import { execFileSync } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const source = path.resolve(root, '../tools/icons/StreamShield-SonicFlow-SolarFlare.png');
const out = path.join(root, 'src/icons');
mkdirSync(out, { recursive: true });

for (const size of [16, 32, 48, 128]) {
    execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-i', source, '-vf',
        "format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(lte(hypot(X-511.5,Y-511.5),512),alpha(X,Y),0)'," +
        'scale=' + size + ':' + size + ':flags=lanczos', path.join(out, 'icon-' + size + '.png')]);
    console.log('icon-' + size + '.png');
}
