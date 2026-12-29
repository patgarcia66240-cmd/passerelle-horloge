// Test complet du serveur : node test.js (durée d'affichage réduite à 3 s pour vérifier l'expiration).
'use strict';
const { spawn } = require('node:child_process');
const fs = require('node:fs'), os = require('node:os'), path = require('node:path');
const assert = require('node:assert/strict');
const ENVOI = 'e'.repeat(32), LECTURE = 'l'.repeat(32), BASE = 'http://127.0.0.1:18080';
const dossier = fs.mkdtempSync(path.join(os.tmpdir(), 'passerelle-'));
const env = { ...process.env, PORT: '18080', DOSSIER_DONNEES: dossier, DUREE_SECONDES: '3', DELAI_ALERTE_SECONDES: '3', HORLOGES: 'gilbert,test,neuve', CLE_ENVOI: ENVOI, CLE_LECTURE: LECTURE };
let p;
const pause = (ms) => new Promise((r) => setTimeout(r, ms));
async function demarrer() {
  p = spawn(process.execPath, [path.join(__dirname, 'server.js')], { env, stdio: ['ignore', 'pipe', 'inherit'] });
  await new Promise((r) => p.stdout.once('data', r));
}
async function arreter() { const fin = new Promise((r) => p.once('exit', r)); p.kill(); await fin; }
async function post(corps, cle = ENVOI) {
  const r = await fetch(BASE + '/', { method: 'POST', headers: { 'X-Cle': cle }, body: typeof corps === 'string' ? corps : JSON.stringify(corps) });
  return [r.status, await r.json()];
}
async function get(horloge, cle = LECTURE) {
  const r = await fetch(`${BASE}/?horloge=${horloge}`, { headers: { 'X-Cle': cle } });
  return [r.status, await r.json()];
}
(async () => {
  await demarrer();
  assert.deepEqual(await get('gilbert'), [200, null]);
  const [, un] = await post({ a: 'gilbert', de: 'xen', texte: 'Premier' });
  const [, deux] = await post({ a: ' Gilbert ', de: 'xen', texte: 'J’arrive à 18 h 😀 — bisous… 👨‍👩‍👧 1️⃣' });
  assert.ok(deux.id > un.id, 'id croissant');
  const [, m] = await get('GILBERT');
  assert.equal(m.id, deux.id);
  assert.equal(m.texte, "J'arrive à 18 h - bisous... 1");
  assert.equal(m.de, 'xen');
  assert.match(m.heure, /^\d\d:\d\d$/);
  assert.ok(m.expire_dans > 0 && m.expire_dans <= 3);
  assert.deepEqual(await get('test'), [200, null], 'horloges indépendantes');
  await arreter(); await demarrer();
  assert.equal((await get('gilbert'))[1]?.id, deux.id, 'survit au redémarrage');
  await pause(3500);
  assert.deepEqual(await get('gilbert'), [200, null], 'expiration');
  for (const mot of ['CLEAR', 'clear', ' Clear\n']) {
    await post({ a: 'gilbert', de: 'xen', texte: 'x' });
    assert.equal((await post({ a: 'gilbert', de: 'xen', texte: mot }))[1].efface, true);
    assert.deepEqual(await get('gilbert'), [200, null], 'CLEAR');
  }
  await post({ a: 'gilbert', de: 'xen', texte: 'Clear est un mot anglais' });
  assert.equal((await get('gilbert'))[1].texte, 'Clear est un mot anglais');
  await post({ a: 'gilbert', de: 'xen', texte: '😀😀' });
  assert.equal((await get('gilbert'))[1].texte, '(emoji)');
  await post({ a: 'gilbert', de: 'xen', texte: 'Coucou 😀, ça va ?' });
  assert.equal((await get('gilbert'))[1].texte, 'Coucou, ça va ?');
  await post({ a: 'gilbert', de: 'xen', texte: 'é'.repeat(900) });
  assert.equal([...(await get('gilbert'))[1].texte].length, 480);
  assert.equal((await post({ a: 'gilbert', texte: 'x' }, LECTURE))[0], 401, "la clé de l'horloge ne peut pas envoyer");
  assert.equal((await post({ a: 'gilbert', texte: 'x' }, ''))[0], 401);
  assert.equal((await get('gilbert', 'faux'))[0], 401);
  assert.equal((await get('gilbert', ENVOI))[0], 200);
  assert.equal((await get('inconnu'))[0], 404);
  assert.equal((await get(''))[0], 400);
  assert.equal((await post({ a: 'constructor', texte: 'x' }))[0], 404);
  assert.equal((await post('pas du json'))[0], 400);
  assert.equal((await post('null'))[0], 400);
  assert.equal((await post({ a: 'gilbert', texte: '  ' }))[0], 400);
  assert.equal((await post({ a: 'gilbert', texte: 'x'.repeat(20000) }))[0], 413);
  assert.equal((await fetch(BASE + '/health')).status, 200);
  assert.equal((await fetch(BASE + '/', { method: 'DELETE' })).status, 405);

  // Alerte : une seule par coupure, retour à la normale, survie au redémarrage
  const alertes = async (cle = ENVOI) => { const r = await fetch(BASE + '/alertes', { headers: { 'X-Cle': cle } }); return [r.status, await r.json()]; };
  const horloge = async (nom) => (await alertes())[1].horloges.find((h) => h.nom === nom);
  assert.equal((await alertes(LECTURE))[0], 401);
  assert.deepEqual(await horloge('neuve').then((h) => h.panne), null, 'une horloge jamais vue ne déclenche rien');
  await get('gilbert');
  assert.ok(!(await horloge('gilbert')).panne || (await horloge('gilbert')).panne.fin, 'répond : pas de coupure ouverte');
  await get('gilbert', ENVOI);
  await pause(4500);
  await get('gilbert', ENVOI); // le téléphone ou le dashboard ne comptent pas comme un signe de l'horloge
  const coupure = (await horloge('gilbert')).panne;
  assert.ok(coupure && !coupure.fin, 'coupure ouverte');
  await pause(4500);
  assert.equal((await horloge('gilbert')).panne.id, coupure.id, 'une seule alerte');
  await arreter(); await demarrer();
  assert.equal((await horloge('gilbert')).panne.id, coupure.id, 'même alerte après un redémarrage');
  await get('gilbert');
  assert.ok((await horloge('gilbert')).panne.fin, 'retour à la normale');
  await pause(4500);
  const suivante = (await horloge('gilbert')).panne;
  assert.ok(suivante.id > coupure.id && !suivante.fin, 'nouvelle coupure, nouvelle alerte');
  await arreter(); await pause(3500); await demarrer();
  await post({ horloge: 'gilbert', lu: 1 }, LECTURE);
  assert.ok((await horloge('gilbert')).panne.fin, 'le bouton compte aussi comme un signe');
  await arreter(); await pause(3500); await demarrer();
  await pause(500);
  assert.ok((await horloge('gilbert')).panne.fin, "l'arrêt du serveur ne déclenche pas d'alerte");
  await get('gilbert');

  // Messages programmés
  const programmer = async (corps, cle = ENVOI) => { const r = await fetch(BASE + '/programmes', { method: 'POST', headers: { 'X-Cle': cle }, body: JSON.stringify(corps) }); return [r.status, await r.json()]; };
  const annuler = async (id, cle = ENVOI) => (await fetch(`${BASE}/programmes?id=${id}`, { method: 'DELETE', headers: { 'X-Cle': cle } })).status;
  const lesProgrammes = async () => (await (await fetch(BASE + '/etat', { headers: { 'X-Cle': ENVOI } })).json()).programmes;
  const dans = (s) => Math.floor(Date.now() / 1000) + s;
  assert.equal((await programmer({ a: 'gilbert', texte: 'x', quand: dans(5) }, LECTURE))[0], 401);
  assert.equal((await programmer({ a: 'gilbert', texte: 'x', quand: dans(-5) }))[0], 400);
  assert.equal((await programmer({ a: 'gilbert', texte: 'x' }))[0], 400);
  assert.equal((await programmer({ a: 'inconnu', texte: 'x', quand: dans(5) }))[0], 404);
  await post({ a: 'gilbert', de: 'xen', texte: 'clear' });
  const [, p1] = await programmer({ a: 'gilbert', de: 'xen', texte: 'À l’heure 😀', quand: dans(3) });
  const [, p2] = await programmer({ a: 'gilbert', de: 'xen', texte: 'Annulé', quand: dans(3) });
  assert.notEqual(p1.id, p2.id);
  assert.equal(await annuler(p2.id, LECTURE), 401);
  assert.equal(await annuler(p2.id), 200);
  assert.equal(await annuler(p2.id), 404);
  assert.deepEqual((await get('gilbert'))[1], null, 'pas avant l\'heure');
  await arreter(); await demarrer();
  assert.equal((await lesProgrammes()).length, 1, 'survit au redémarrage');
  await pause(3500);
  const [, parti] = await get('gilbert');
  assert.equal(parti?.texte, "À l'heure");
  assert.equal((await lesProgrammes()).length, 0);
  await post({ horloge: 'gilbert', lu: parti.id }, LECTURE);
  const lecture1 = (await alertes())[1].horloges[0].lecture;
  assert.equal(lecture1.id, parti.id); assert.equal(lecture1.texte, "À l'heure"); assert.ok(lecture1.lu_le);
  await programmer({ a: 'gilbert', texte: 'Trop tard', quand: dans(1) });
  await arreter(); await pause(5500); await demarrer(); await pause(1500);
  assert.equal((await get('gilbert'))[1], null, 'un message manqué ne s\'affiche pas en retard');
  assert.equal((await (await fetch(BASE + '/etat', { headers: { 'X-Cle': ENVOI } })).json()).historique[0].fin, 'manque');

  // Tableau de bord et historique
  const etat = async (cle = ENVOI) => { const r = await fetch(BASE + '/etat', { headers: { 'X-Cle': cle } }); return [r.status, await r.json()]; };
  const vider = async (cle = ENVOI) => (await fetch(BASE + '/historique', { method: 'DELETE', headers: { 'X-Cle': cle } })).status;
  assert.equal((await etat(LECTURE))[0], 401, "la clé de l'horloge ne voit pas l'historique");
  assert.equal(await vider(LECTURE), 401);
  await post({ a: 'gilbert', de: 'xen', texte: 'clear' });
  assert.equal(await vider(), 200);
  assert.equal((await etat())[1].historique.length, 0);
  await post({ a: 'gilbert', de: 'xen', texte: 'A' });
  await get('gilbert', ENVOI);
  assert.equal((await etat())[1].historique[0].recupere_le, null, "seule l'horloge marque un message comme récupéré");
  await get('gilbert');
  await post({ a: 'gilbert', de: 'xen', texte: 'B' });
  await post({ a: 'gilbert', de: 'xen', texte: 'CLEAR' });
  await post({ a: 'gilbert', de: 'xen', texte: 'C' });
  await pause(3500);
  await post({ a: 'gilbert', de: 'xen', texte: 'D' });
  let e = (await etat())[1];
  assert.deepEqual(e.historique.map((h) => [h.texte, h.fin, !!h.recupere_le]), [['D', null, false], ['C', 'expire', false], ['B', 'efface', false], ['A', 'remplace', true]]);
  assert.equal(e.horloges[0].message.texte, 'D');
  assert.ok(e.horloges[0].vue);

  // Accusé de lecture
  const [idD, idC] = e.historique.map((h) => h.id);
  const dansHistorique = async (id) => (await etat())[1].historique.find((h) => h.id === id);
  assert.deepEqual(await post({ horloge: 'gilbert', lu: idD }, LECTURE), [200, { ok: true, connu: true }]);
  const lecture = (await dansHistorique(idD)).lu_le;
  assert.ok(lecture && (await dansHistorique(idD)).recupere_le);
  assert.equal((await get('gilbert'))[1].texte, 'D', 'lire ne retire pas le message');
  await pause(1100);
  assert.equal((await post({ horloge: 'Gilbert', lu: idD }, LECTURE))[0], 200);
  assert.equal((await dansHistorique(idD)).lu_le, lecture, 'la première heure est gardée');
  await post({ horloge: 'gilbert', lu: idC }, LECTURE);
  assert.ok((await dansHistorique(idC)).lu_le, 'accusé tardif sur un message expiré');
  assert.deepEqual(await post({ horloge: 'gilbert', lu: 1 }, LECTURE), [200, { ok: true, connu: false }]);
  assert.deepEqual((await post({ horloge: 'test', lu: idD }, LECTURE))[1], { ok: true, connu: false }, "pas le message d'une autre horloge");
  assert.equal((await post({ horloge: 'gilbert', lu: idD }, 'faux'))[0], 401);
  assert.equal((await post({ horloge: 'gilbert', lu: idD }))[0], 400, "la clé d'envoi ne peut pas simuler une lecture");
  assert.equal((await post({ horloge: 'gilbert', lu: 'x', a: 'gilbert', texte: 'x' }, LECTURE))[0], 401);
  await arreter(); await demarrer();
  assert.equal((await etat())[1].historique.length, 4, "l'historique survit au redémarrage");
  await vider();
  e = (await etat())[1];
  assert.deepEqual(e.historique.map((h) => h.texte), ['D'], 'vider garde le message en cours');
  for (let i = 0; i < 505; i++) await post({ a: 'test', de: 'xen', texte: 'n' + i });
  assert.equal((await etat())[1].historique.length, 500);
  const page = await fetch(BASE + '/');
  assert.equal(page.status, 200);
  assert.match(page.headers.get('content-type'), /text\/html/);
  assert.ok(!(await page.text()).includes('n504'), 'la page seule ne contient aucun message');
  await arreter();
  fs.rmSync(dossier, { recursive: true });
  console.log('Tout est bon.');
})().catch((e) => { console.error(e); p?.kill(); process.exit(1); });
