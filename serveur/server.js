// Passerelle SMS -> horloge e-paper. Node.js seul, aucune dépendance.
//   POST /                  {"a":"gilbert","de":"xen","texte":"..."}   en-tête X-Cle : clé d'envoi
//   POST /                  {"horloge":"gilbert","lu":<id>}   accusé de lecture   en-tête X-Cle : clé de lecture
//   GET  /?horloge=gilbert  -> le message en cours, ou null            en-tête X-Cle : clé de lecture (ou d'envoi)
//   GET  /                  -> le tableau de bord (page seule, sans aucune donnée)
//   GET  /etat              -> horloges et historique, pour le tableau de bord   en-tête X-Cle : clé d'envoi
//   GET  /alertes           -> horloges muettes et dernière lecture, pour l'appli   en-tête X-Cle : clé d'envoi
//   POST /programmes        {"a":"papa","de":"xen","texte":"...","quand":<secondes Unix>}   en-tête X-Cle : clé d'envoi
//   DELETE /programmes?id=  -> annule un message programmé            en-tête X-Cle : clé d'envoi
//   DELETE /historique      -> vide l'historique                      en-tête X-Cle : clé d'envoi
//   GET  /health            -> ok (sans clé, pour Docker)
'use strict';
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const { createHash, timingSafeEqual } = require('node:crypto');

const PORT = Number(process.env.PORT || 8080);
const FICHIER = path.join(process.env.DOSSIER_DONNEES || '/data', 'messages.json');
const DUREE = Number(process.env.DUREE_SECONDES || 3600);
const DELAI_ALERTE = Number(process.env.DELAI_ALERTE_SECONDES || 900); // 15 minutes sans signe = alerte
const FUSEAU = process.env.FUSEAU || 'Europe/Paris';
const HORLOGES = (process.env.HORLOGES || 'gilbert').split(',').map(normaliserNom).filter(Boolean);
const { CLE_ENVOI = '', CLE_LECTURE = '' } = process.env;
const TEXTE_MAX = 480;
const CORPS_MAX = 8 * 1024;
const HISTORIQUE_MAX = 500;
const PROGRAMMES_MAX = 50;
const UN_AN = 366 * 86400;

if (CLE_ENVOI.length < 24 || CLE_LECTURE.length < 24 || CLE_ENVOI === CLE_LECTURE) {
  console.error('CLE_ENVOI et CLE_LECTURE sont obligatoires, différentes, et de 24 caractères minimum.');
  process.exit(1);
}
if (!(DUREE > 0) || !(DELAI_ALERTE > 0)) {
  console.error('DUREE_SECONDES et DELAI_ALERTE_SECONDES doivent être des nombres positifs.');
  process.exit(1);
}

// --- Stockage : un message par horloge + l'historique, dans un fichier pour survivre à un redémarrage ---
let etat = { dernierId: 0, messages: {}, historique: [], vues: {}, pannes: {}, programmes: [], dernierProgramme: 0 };
try {
  etat = { ...etat, ...JSON.parse(fs.readFileSync(FICHIER, 'utf8')) };
} catch (e) {
  if (e.code !== 'ENOENT') {
    console.error('Fichier de messages illisible, mis de côté, on repart à vide :', e.message);
    try { fs.renameSync(FICHIER, FICHIER + '.illisible'); } catch { /* rien à sauver */ }
  }
}

function enregistrer(changements) {
  const nouvelEtat = { ...etat, ...changements };
  const temporaire = FICHIER + '.tmp';
  fs.writeFileSync(temporaire, JSON.stringify(nouvelEtat), { mode: 0o600 });
  fs.renameSync(temporaire, FICHIER); // remplacement d'un seul coup : jamais de fichier à moitié écrit
  etat = nouvelEtat;
}

const maintenant = () => Math.floor(Date.now() / 1000);

/** Retire le message de l'horloge et note dans l'historique pourquoi : expire, efface ou remplace. */
function terminer(horloge, fin) {
  const { [horloge]: ancien, ...messages } = etat.messages;
  if (!ancien) return {};
  return { messages, historique: etat.historique.map((h) => (h.id === ancien.id ? { ...h, fin } : h)) };
}

function afficher(horloge, message, autres = {}) {
  const { messages = etat.messages, historique = etat.historique } = terminer(horloge, 'remplace');
  enregistrer({
    ...autres,
    dernierId: message.id,
    messages: { ...messages, [horloge]: message },
    historique: [...historique, { ...message, horloge, fin: null, recupere_le: null, lu_le: null }].slice(-HISTORIQUE_MAX),
  });
}

function lireMessage(horloge) {
  const m = etat.messages[horloge];
  if (!m) return null;
  const reste = m.envoye + DUREE - maintenant();
  if (reste <= 0) {
    enregistrer(terminer(horloge, 'expire'));
    return null;
  }
  return { id: m.id, de: m.de, texte: m.texte, envoye: m.envoye, heure: heureLocale(m.envoye), expire_dans: reste };
}

// --- Présence des horloges : une seule alerte par coupure ---
const demarrage = maintenant();
const vues = new Map(Object.entries(etat.vues)); // dernier signe de chaque horloge, en mémoire
const SAUVEGARDE_VUES = 300; // sur le disque toutes les 5 minutes au plus : inutile de l'user à chaque scrutation

/** L'horloge vient de donner signe de vie : on ferme la coupure en cours, s'il y en a une. */
function signeDeVie(horloge) {
  const heure = maintenant();
  vues.set(horloge, heure);
  const panne = etat.pannes[horloge];
  const retour = panne && !panne.fin;
  if (!retour && heure - (etat.vues[horloge] ?? 0) < SAUVEGARDE_VUES) return;
  enregistrer({
    vues: Object.fromEntries(vues),
    ...(retour && { pannes: { ...etat.pannes, [horloge]: { ...panne, fin: heure } } }),
  });
  if (retour) console.log(`${horloge} : l'horloge répond de nouveau`);
}

/** Ouvre une coupure pour chaque horloge muette. Elle reste ouverte, donc unique, jusqu'au prochain signe. */
function surveillerHorloges() {
  for (const horloge of HORLOGES) {
    const vue = vues.get(horloge);
    const panne = etat.pannes[horloge];
    // Jamais vue : pas encore installée, rien à signaler. Après un redémarrage du serveur, on lui laisse le délai entier.
    if (!vue || (panne && !panne.fin) || maintenant() - Math.max(vue, demarrage) < DELAI_ALERTE) continue;
    enregistrer({ pannes: { ...etat.pannes, [horloge]: { id: maintenant(), debut: vue, fin: null } } });
    console.log(`${horloge} : ALERTE, aucun signe depuis ${DELAI_ALERTE} s`);
  }
}

function etatHorloge(nom) {
  return { nom, vue: vues.get(nom) ?? null, panne: etat.pannes[nom] ?? null };
}

/** Le dernier message lu (bouton pressé) sur cette horloge, pour prévenir le téléphone. */
function derniereLecture(nom) {
  const lus = etat.historique.filter((h) => h.horloge === nom && h.lu_le);
  if (!lus.length) return null;
  const { id, texte, lu_le } = lus.reduce((a, b) => (b.lu_le >= a.lu_le ? b : a));
  return { id, texte, lu_le };
}

// --- Messages programmés ---
function envoyerProgrammes() {
  const dus = etat.programmes.filter((p) => p.quand <= maintenant()).sort((a, b) => a.quand - b.quand);
  for (const p of dus) {
    const programmes = etat.programmes.filter((q) => q.id !== p.id);
    const envoye = maintenant();
    if (envoye - p.quand > DUREE) {
      // Serveur arrêté à l'heure prévue : trop tard pour l'afficher, mais on le dit dans l'historique.
      const id = Math.max(envoye, etat.dernierId + 1);
      const trace = { id, horloge: p.horloge, de: p.de, texte: p.texte, envoye: p.quand, programme: true, fin: 'manque', recupere_le: null, lu_le: null };
      enregistrer({ programmes, dernierId: id, historique: [...etat.historique, trace].slice(-HISTORIQUE_MAX) });
      console.log(`${p.horloge} : message programmé manqué`);
      continue;
    }
    lireMessage(p.horloge);
    afficher(p.horloge, { id: Math.max(envoye, etat.dernierId + 1), de: p.de, texte: p.texte, envoye, programme: true }, { programmes });
    console.log(`${p.horloge} : message programmé envoyé`);
  }
}

function noterPassage(horloge, message) {
  signeDeVie(horloge);
  if (message && etat.historique.some((h) => h.id === message.id && !h.recupere_le)) {
    enregistrer({ historique: etat.historique.map((h) => (h.id === message.id ? { ...h, recupere_le: maintenant() } : h)) });
  }
}

/** Le bouton de l'horloge a été pressé. Un accusé renvoyé après une coupure garde la première heure. */
function noterLecture(horloge, id) {
  const m = etat.historique.find((h) => h.id === id && h.horloge === horloge);
  if (!m) return false;
  if (!m.lu_le) {
    const heure = maintenant();
    enregistrer({
      historique: etat.historique.map((h) => (h === m ? { ...h, lu_le: heure, recupere_le: h.recupere_le ?? heure } : h)),
    });
    console.log(`${horloge} : message ${id} lu`);
  }
  return true;
}

// --- Outils ---
function normaliserNom(nom) {
  return String(nom ?? '').normalize('NFD').replace(/\p{M}/gu, '').trim().toLowerCase();
}

function heureLocale(secondes) {
  return new Date(secondes * 1000).toLocaleTimeString('fr-FR', { timeZone: FUSEAU, hour: '2-digit', minute: '2-digit' });
}

// Convertit le SMS en texte affichable : l'écran n'a ni emojis ni guillemets typographiques.
function convertir(texte, max) {
  const propre = texte
    .normalize('NFC')
    .replace(/[\u2018\u2019\u02BC]/g, "'")
    .replace(/[\u201C\u201D]/g, '"')
    .replace(/[\u2013\u2014]/g, '-')
    .replace(/\u2026/g, '...')
    .replace(/[\p{Extended_Pictographic}\p{RI}\p{Emoji_Modifier}\u{E0020}-\u{E007F}\u200D\uFE0F\u20E3]/gu, '')
    .replace(/[\u00A0\u202F\t]/g, ' ')
    .replace(/\r\n?/g, '\n')
    .replace(/[^\P{C}\n]/gu, '')
    .replace(/ {2,}/g, ' ')
    .replace(/ +([,.])/g, '$1') // l'emoji retiré laisse un espace avant la virgule
    .trim();
  const lettres = [...propre];
  return lettres.length > max ? lettres.slice(0, max - 3).join('') + '...' : propre;
}

const empreinte = (s) => createHash('sha256').update(s).digest();
const cleValide = (recue, attendue) => timingSafeEqual(empreinte(recue), empreinte(attendue));

function lireCorps(req) {
  return new Promise((resolve, reject) => {
    const morceaux = [];
    let taille = 0;
    req.on('data', (m) => {
      taille += m.length;
      if (taille <= CORPS_MAX) morceaux.push(m);
    });
    req.on('end', () => (taille > CORPS_MAX
      ? reject(new Erreur(413, 'message trop gros'))
      : resolve(Buffer.concat(morceaux).toString('utf8'))));
    req.on('error', reject);
  });
}

class Erreur extends Error {
  constructor(code, message) { super(message); this.code = code; }
}

function repondre(res, code, donnees) {
  const corps = JSON.stringify(donnees);
  res.writeHead(code, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(corps),
    'Cache-Control': 'no-store',
  });
  res.end(corps);
}

function exigerHorloge(nom) {
  const horloge = normaliserNom(nom);
  if (!horloge) throw new Erreur(400, 'horloge manquante');
  if (!HORLOGES.includes(horloge)) throw new Erreur(404, 'horloge inconnue');
  return horloge;
}

// --- Les deux actions ---
async function programmer(req, res) {
  let corps;
  try {
    corps = JSON.parse(await lireCorps(req));
  } catch (e) {
    throw e instanceof Erreur ? e : new Erreur(400, 'JSON invalide');
  }
  if (typeof corps?.texte !== 'string' || !corps.texte.trim()) throw new Erreur(400, 'texte manquant');
  const horloge = exigerHorloge(corps.a);
  const { quand } = corps;
  if (!Number.isInteger(quand)) throw new Erreur(400, 'heure manquante');
  if (quand <= maintenant()) throw new Erreur(400, 'cette heure est déjà passée');
  if (quand > maintenant() + UN_AN) throw new Erreur(400, 'un an maximum');
  if (etat.programmes.length >= PROGRAMMES_MAX) throw new Erreur(400, 'trop de messages programmés');
  const id = Math.max(maintenant(), etat.dernierProgramme + 1);
  const p = { id, horloge, de: convertir(String(corps.de ?? ''), 40), texte: convertir(corps.texte, TEXTE_MAX) || '(emoji)', quand };
  enregistrer({ dernierProgramme: id, programmes: [...etat.programmes, p] });
  console.log(`${horloge} : message programmé ${id}`);
  repondre(res, 200, { ok: true, id });
}

function annuler(url, res) {
  const id = Number(url.searchParams.get('id'));
  const programmes = etat.programmes.filter((p) => p.id !== id);
  if (programmes.length === etat.programmes.length) throw new Erreur(404, 'message déjà parti ou annulé');
  enregistrer({ programmes });
  console.log(`message programmé ${id} annulé`);
  repondre(res, 200, { ok: true });
}

async function recevoir(req, res, cle) {
  const estHorloge = cleValide(cle, CLE_LECTURE);
  if (!estHorloge && !cleValide(cle, CLE_ENVOI)) throw new Erreur(401, 'clé refusée');
  let corps;
  try {
    corps = JSON.parse(await lireCorps(req));
  } catch (e) {
    throw e instanceof Erreur ? e : new Erreur(400, 'JSON invalide');
  }
  if (estHorloge) {
    // L'horloge ne peut que signaler une lecture, jamais envoyer un message.
    if (!Number.isInteger(corps?.lu)) throw new Erreur(401, 'clé refusée');
    const horloge = exigerHorloge(corps.horloge);
    signeDeVie(horloge);
    // Un id inconnu (historique vidé) reçoit aussi 200, sinon l'horloge réessaierait sans fin.
    return repondre(res, 200, { ok: true, connu: noterLecture(horloge, corps.lu) });
  }
  if (typeof corps?.texte !== 'string' || !corps.texte.trim()) throw new Erreur(400, 'texte manquant');
  const horloge = exigerHorloge(corps.a);

  lireMessage(horloge); // range d'abord un message arrivé à expiration
  if (corps.texte.trim().toUpperCase() === 'CLEAR') {
    const changements = terminer(horloge, 'efface');
    if (changements.messages) enregistrer(changements);
    console.log(`${horloge} : message effacé`);
    return repondre(res, 200, { ok: true, efface: true });
  }

  const envoye = maintenant();
  // L'id est l'heure en secondes, toujours croissant : il tient dans un uint32_t côté ESP.
  const id = Math.max(envoye, etat.dernierId + 1);
  const texte = convertir(corps.texte, TEXTE_MAX) || '(emoji)';
  afficher(horloge, { id, de: convertir(String(corps.de ?? ''), 40), texte, envoye });
  console.log(`${horloge} : message ${id} reçu`); // jamais le texte dans les journaux
  repondre(res, 200, { ok: true, id });
}

function donner(url, res, cle) {
  const estHorloge = cleValide(cle, CLE_LECTURE);
  if (!estHorloge && !cleValide(cle, CLE_ENVOI)) throw new Erreur(401, 'clé refusée');
  const horloge = exigerHorloge(url.searchParams.get('horloge'));
  const message = lireMessage(horloge);
  if (estHorloge) noterPassage(horloge, message);
  repondre(res, 200, message);
}

// --- Tableau de bord ---
const PAGE = fs.readFileSync(path.join(__dirname, 'tableau.html'));
const empreintes = (balise) => [...PAGE.toString().matchAll(new RegExp(`<${balise}>([\\s\\S]*?)</${balise}>`, 'g'))]
  .map((m) => `'sha256-${empreinte(m[1]).toString('base64')}'`).join(' ');
const ENTETES_PAGE = {
  'Content-Type': 'text/html; charset=utf-8',
  'Cache-Control': 'no-store',
  'X-Robots-Tag': 'noindex, nofollow',
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'no-referrer',
  // Seuls le script et le style de cette page sont acceptés, et elle ne parle qu'à ce serveur.
  'Content-Security-Policy': `default-src 'none'; script-src ${empreintes('script')}; style-src ${empreintes('style')}; `
    + "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
};

function donnerEtat(res) {
  const horloges = HORLOGES.map((nom) => ({ ...etatHorloge(nom), message: lireMessage(nom) }));
  repondre(res, 200, { maintenant: maintenant(), delai_alerte: DELAI_ALERTE, horloges, programmes: [...etat.programmes].sort((a, b) => a.quand - b.quand), historique: [...etat.historique].reverse() });
}

function viderHistorique(res) {
  const enCours = new Set(Object.values(etat.messages).map((m) => m.id));
  enregistrer({ historique: etat.historique.filter((h) => enCours.has(h.id)) });
  console.log('historique vidé');
  repondre(res, 200, { ok: true });
}

const ACTIONS_PRIVEES = new Set(['GET /etat', 'GET /alertes', 'DELETE /historique', 'POST /programmes', 'DELETE /programmes']);

const serveur = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://passerelle');
    if (req.method === 'GET' && url.pathname === '/health') return repondre(res, 200, 'ok');
    const cle = String(req.headers['x-cle'] ?? '');
    const action = `${req.method} ${url.pathname}`;
    if (ACTIONS_PRIVEES.has(action)) {
      if (!cleValide(cle, CLE_ENVOI)) throw new Erreur(401, 'clé refusée');
      if (action === 'POST /programmes') return await programmer(req, res);
      if (action === 'DELETE /programmes') return annuler(url, res);
      if (action === 'GET /alertes') return repondre(res, 200, { maintenant: maintenant(), horloges: HORLOGES.map((nom) => ({ ...etatHorloge(nom), lecture: derniereLecture(nom) })) });
      return action === 'GET /etat' ? donnerEtat(res) : viderHistorique(res);
    }
    if (url.pathname !== '/') throw new Erreur(404, 'adresse inconnue');
    if (req.method === 'GET' && !url.searchParams.has('horloge')) {
      res.writeHead(200, ENTETES_PAGE);
      return res.end(PAGE);
    }
    if (req.method === 'POST') return await recevoir(req, res, cle);
    if (req.method === 'GET') return donner(url, res, cle);
    throw new Erreur(405, 'méthode refusée');
  } catch (e) {
    if (!(e instanceof Erreur)) console.error(e);
    if (!res.headersSent) repondre(res, e instanceof Erreur ? e.code : 500, { erreur: e instanceof Erreur ? e.message : 'erreur interne' });
  }
});

serveur.requestTimeout = 15000;
setInterval(() => {
  try { surveillerHorloges(); } catch (e) { console.error(e); }
}, Math.min(30, DELAI_ALERTE / 3) * 1000).unref();
setInterval(() => {
  try { envoyerProgrammes(); } catch (e) { console.error(e); }
}, 1000).unref();
serveur.listen(PORT, () => console.log(`Passerelle prête sur le port ${PORT}, horloges : ${HORLOGES.join(', ')}`));
process.on('SIGTERM', () => serveur.close(() => process.exit(0)));
