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
- Serveur en ligne sur Hostinger (projet Docker `passerelle-horloge`, `HORLOGES=papa`). Il télécharge le code d'un commit précis de ce dépôt : pousser sur GitHub ne met rien à jour en ligne.
- Appli 1.2 : choix horloge seule ou horloge + SMS, notifications (horloge muette, message lu), lien vers le dashboard pour programmer un message.
- Le nom du contact dans l'appli doit être le nom de l'horloge : « Papa » pour `papa`. Choix de l'utilisatrice, ne pas séparer les deux.
- En ligne de commande, Gradle 8.9 demande un JDK 17 ou 21.
- Depuis l'émulateur, la passerelle locale s'appelle `http://10.0.2.2:8095` (autorisé dans la version de test uniquement).

## Reste à faire
- Partie ESP : lire avec `?horloge=papa` et envoyer l'accusé `{"horloge":"papa","lu":<id>}`.
