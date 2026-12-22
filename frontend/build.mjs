import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const assetsDir = path.join(rootDir, 'app', 'src', 'main', 'assets');

const css = fs.readFileSync(path.join(__dirname, 'styles.css'), 'utf8');
const body = fs.readFileSync(path.join(__dirname, 'body.html'), 'utf8');
const js = fs.readFileSync(path.join(__dirname, 'app.js'), 'utf8');

// Syntax check JS without executing
new Function(js);

// Hygiene assertions
const forbidden = ['dbgta.or.kr', 'eval(', 'document.write('];
for (const token of forbidden) {
  if (css.includes(token) || body.includes(token) || js.includes(token)) {
    throw new Error(`Forbidden token detected in frontend source: ${token}`);
  }
}

const html = `<!doctype html>
<html lang="ko">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'none';" />
  <link rel="icon" href="data:," />
  <title>도봉 테코</title>
  <link rel="stylesheet" href="./tool.css" />
</head>
<body>
${body}
<script src="./tool.js"></script>
</body>
</html>
`;

fs.mkdirSync(assetsDir, { recursive: true });
fs.writeFileSync(path.join(assetsDir, 'tool.css'), css, 'utf8');
fs.writeFileSync(path.join(assetsDir, 'tool.js'), js, 'utf8');
fs.writeFileSync(path.join(assetsDir, 'tool.html'), html, 'utf8');

console.log(`Built assets to ${assetsDir} (html=${html.length}B, css=${css.length}B, js=${js.length}B)`);
