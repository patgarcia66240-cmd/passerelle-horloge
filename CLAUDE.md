# Passerelle SMS vers horloge e-paper

Répondre en français, simplement. Quand il y a plusieurs choix, les présenter en QCM.
Le mode d'emploi complet et les contrats HTTP sont dans `README.md`.

## Ce que fait le projet
Un SMS envoyé depuis le téléphone part normalement. L'appli Android l'envoie aussi en HTTP à la passerelle, et l'horloge ESP32 / ESP8266 vient le chercher en scrutation.

- `serveur/` : `server.js` (Node.js sans dépendance), `tableau.html` (dashboard), `test.js`, `Dockerfile`
- `serveur/docker-compose.local.yml` : essai sur PC avec Docker Desktop, http://localhost:8095, clés d'essai
- `simulateur/` : page d'essai http://localhost:8096 (téléphone + horloge simulés), lancée par le compose local, jamais en ligne
- `serveur/docker-compose.yml` : Hostinger, derrière le Traefik existant, sous xendev.eu/passerelle-horloge
- `android/` : appli Kotlin (service de surveillance des SMS envoyés + envoi direct de secours)
- `maquette/` : captures du dashboard

## Règles à garder
- Un seul message par horloge, affiché une heure ; un nouveau message remplace l'ancien ; CLEAR (toute casse) efface.
- L'historique (500 messages) reste dans le dashboard, même après effacement sur l'horloge.
- Deux clés : `CLE_ENVOI` (téléphone et dashboard) et `CLE_LECTURE` (horloge, ne peut pas envoyer).
- Un message est « lu » quand l'horloge envoie son accusé (bouton pressé, `POST` avec `CLE_LECTURE`) : distinct de « récupéré », et sans effet sur l'affichage.
- Un message est « récupéré » au premier GET fait avec `CLE_LECTURE`.
- Projet Docker séparé : ne toucher ni au site xendev.eu, ni à n8n, ni à Traefik.
- Jamais de vraie clé dans les fichiers : le dépôt GitHub sera public.
- Ne pas déployer ni pousser sur GitHub sans accord explicite.

## Commandes
Depuis `serveur/` :
- Tests : `node test.js`
- Lancer ou mettre à jour : `docker compose -f docker-compose.local.yml up -d --build`
- Arrêter : `docker compose -f docker-compose.local.yml down`

## État au 29/12/2026
- Serveur et dashboard testés ; le container tourne dans Docker Desktop.
- L'appli Android compile avec Gradle 8.9 (JDK 17 ou 21, pas le JDK 25 d'Android Studio en ligne de commande) et marche dans l'émulateur API 35 : SMS envoyés avec Google Messages, autre numéro ignoré, mini-appli sans doublon, nouvel essai après panne, CLEAR. Pas encore essayée sur un vrai téléphone, ni après un redémarrage.
- Depuis l'émulateur, la passerelle locale s'appelle `http://10.0.2.2:8095` (autorisé dans la version de test uniquement, voir `android/app/src/debug`).
- Rien n'est déployé, le dépôt GitHub n'existe pas encore.

## À décider
1. Créer le dépôt public `patgarcia66240-cmd/passerelle-horloge`, puis déployer sur Hostinger (README, partie 1).
