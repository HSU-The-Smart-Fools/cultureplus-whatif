// 로컬 시연 전용 인증 중계(2026-11-29 저장소용): 127.0.0.1:<listen> → 게이트웨이 127.0.0.1:<target> 로 전달하며 demo 인증을 붙인다.
// 브라우저 로그인 창 없이 쓰기 위함. 127.0.0.1 에서만 열리므로 다른 기기에서 직접 접속할 수 없다(화면 서버가 대신 전달).
// 사용: node authproxy.cjs <비공개폴더> [listen=18091] [target=18090]   (비밀번호: <비공개폴더>/http_password, 출력하지 않음)
const http = require('http'), fs = require('fs'), path = require('path');
const [dir, listen = '18091', target = '18090'] = process.argv.slice(2);
if (!dir) { console.error('usage: node authproxy.cjs <private-dir> [listen] [target]'); process.exit(2); }
const auth = 'Basic ' + Buffer.from('demo:' + fs.readFileSync(path.join(dir, 'http_password'), 'utf8').trim()).toString('base64');
http.createServer((req, res) => {
  const p = http.request({ host: '127.0.0.1', port: +target, path: req.url, method: req.method, headers: { ...req.headers, host: '127.0.0.1:' + target, authorization: auth } },
    r => { res.writeHead(r.statusCode, r.headers); r.pipe(res); });
  p.on('error', () => { if (!res.headersSent) res.writeHead(502); res.end(); });
  req.pipe(p);
}).listen(+listen, '127.0.0.1', () => console.log(`authproxy 127.0.0.1:${listen} -> ${target}`));
