// Simulateur pour essais sur PC : joue le téléphone (envoi) et l'horloge ESP32 (scrutation).
// Il parle à la passerelle en HTTP avec les vraies clés de chacun, comme le feront les vrais appareils.
// À ne jamais mettre en ligne : il enverrait des messages sans demander de clé.
'use strict';
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const { CLE_ENVOI, CLE_LECTURE, PASSERELLE = 'http://127.0.0.1:8080', PORT = '8080' } = process.env;
const PAGE = path.join(__dirname, 'simulateur.html');

async function relayer(res, url, options) {
  try {
    const r = await fetch(url, { ...options, signal: AbortSignal.timeout(8000) });
    res.writeHead(r.status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(await r.text());
  } catch {
    res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ erreur: 'passerelle injoignable' }));
  }
}

http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://simulateur');
  const action = `${req.method} ${url.pathname}`;
  if (action === 'GET /') {
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
    return res.end(fs.readFileSync(PAGE));
  }
  // Exiger du JSON empêche un autre site ouvert dans le navigateur d'envoyer des messages en douce.
  if (action === 'POST /telephone' && req.headers['content-type'] === 'application/json') {
    let corps = '';
    for await (const morceau of req.setEncoding('utf8')) corps += morceau;
    return relayer(res, `${PASSERELLE}/`, { method: 'POST', headers: { 'X-Cle': CLE_ENVOI }, body: corps });
  }
  if (action === 'POST /bouton' && req.headers['content-type'] === 'application/json') {
    let corps = '';
    for await (const morceau of req.setEncoding('utf8')) corps += morceau;
    return relayer(res, `${PASSERELLE}/`, { method: 'POST', headers: { 'X-Cle': CLE_LECTURE }, body: corps });
  }
  if (action === 'GET /horloge') {
    const nom = encodeURIComponent(url.searchParams.get('horloge') ?? '');
    return relayer(res, `${PASSERELLE}/?horloge=${nom}`, { headers: { 'X-Cle': CLE_LECTURE } });
  }
  res.writeHead(404).end();
}).listen(Number(PORT), () => console.log(`Simulateur prêt, passerelle : ${PASSERELLE}`));
process.on('SIGTERM', () => process.exit(0));
