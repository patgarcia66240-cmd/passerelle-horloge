# Passerelle SMS vers horloge e-paper

    SMS envoyé -> téléphone de Gilbert
         \-> appli Android -> https://xendev.eu/passerelle-horloge -> horloge (scrutation)

- `serveur/` : Node.js sans dépendance et tableau de bord, dans un container branché sur Traefik.
- `android/` : application Kotlin sans dépendance (service en arrière-plan + mini-appli de secours).

## 1. Déployer le serveur sans toucher au site

Même modèle que `pc-download` (xendev.eu/remote) : un projet Docker séparé, avec sa propre route Traefik.
Aucun port n'est ouvert, et ni le site, ni n8n, ni Traefik ne sont modifiés.

1. Crée le dépôt GitHub **public** `patgarcia66240-cmd/passerelle-horloge` et pousse-y ce dossier. Il ne contient aucun secret.
2. Fabrique deux clés différentes. Dans PowerShell, lance deux fois : `[guid]::NewGuid().ToString('N')`
3. Sur le VPS, crée un nouveau projet Docker nommé `passerelle-horloge` avec le contenu de `serveur/docker-compose.yml`, et ces variables :

       CLE_ENVOI=première clé (téléphone)
       CLE_LECTURE=deuxième clé (horloge)
       HORLOGES=gilbert

   Depuis hPanel : Docker Manager > Compose. En SSH : mets le fichier et un `.env` dans un dossier, puis `docker compose up -d --build`.
4. Vérifie, depuis PowerShell. La réponse attendue est `null` (aucun message) :

       curl.exe -H "X-Cle: TA_CLE_LECTURE" "https://xendev.eu/passerelle-horloge?horloge=gilbert"

5. Ouvre https://xendev.eu et https://xendev.eu/remote : ils doivent s'afficher comme avant.

**Revenir en arrière** : supprime le projet `passerelle-horloge`. La route disparaît, le reste n'a pas bougé.
**Ajouter une horloge** : `HORLOGES=gilbert,autre`, puis redéploie le projet.
**Page 404 du site au lieu de `null`** : attends 15 secondes (Traefik attend que le container soit sain), puis regarde les journaux du container.

### Tableau de bord

Ouvre https://xendev.eu/passerelle-horloge dans un navigateur et entre `CLE_ENVOI` (gardée sur cet appareil).
On y voit le message en cours, l'historique avec l'heure d'envoi, si l'horloge a récupéré chaque message, s'il a été lu (bouton pressé) et quand, et si l'horloge est en ligne.

- **Alerte** : après 15 minutes sans signe de l'horloge, un bandeau rouge s'affiche. Une seule alerte par coupure, fermée au retour. Une horloge jamais connectée ne déclenche rien.
- **Message programmé** : texte, jour et heure ; il part sur l'horloge seulement, sans SMS, et peut être annulé avant. Si le serveur est arrêté à l'heure prévue, il part au retour s'il a moins d'une heure de retard, sinon il est noté « non affiché ».
- L'historique garde les 500 derniers messages. CLEAR ou un nouveau message vide l'horloge, pas l'historique.
- « Récupéré » veut dire que l'horloge a demandé et reçu la réponse, pas que l'écran l'a forcément dessinée.
- L'horloge doit utiliser `CLE_LECTURE` : une lecture faite avec `CLE_ENVOI` ne compte pas comme une récupération.
- L'heure d'envoi est celle où le message arrive au serveur.

**Mettre à jour un serveur déjà déployé** : pousse les fichiers sur GitHub, puis `docker compose up -d --build` (ou redéploie le projet dans hPanel). L'historique est conservé.

## 2. Installer l'application Android

**Avec un câble (le plus simple, pas de blocage des autorisations)** : active le débogage USB, puis `adb install passerelle-horloge.apk`,
ou ouvre le dossier `android` dans Android Studio et clique sur Run.

**Sans câble** : copie l'APK sur le téléphone et ouvre-le. Si Android refuse ensuite l'accès aux SMS :
Paramètres > Applications > Passerelle horloge > menu en haut à droite > « Autoriser les paramètres restreints ».

L'APK peut aussi être compilé par GitHub (onglet Actions, « APK Android »). Il aura une autre signature : désinstalle l'ancien avant.

**Notifications** (carte du même nom, éteintes au départ) : horloge qui ne répond plus, et message lu. L'appli interroge la passerelle toutes les 15 minutes, la fréquence la plus courte permise par Android : l'alerte arrive donc entre 15 et 30 minutes après la coupure.

Dans l'application :
1. Réglages : colle `CLE_ENVOI`, ajoute le contact (« Choisir dans mes contacts » ou « Saisir », prénom = nom de l'horloge), puis « Enregistrer et tester la connexion ».
2. Active « Relayer les SMS envoyés avec mon appli habituelle ».
3. « Ne pas laisser la batterie l'arrêter » : choisis « Non optimisée » pour Passerelle horloge.
4. Dans Google Messages, coupe les chats RCS : Paramètres des messages > Chats RCS. Un message RCS n'est pas un SMS.

Seuls les SMS envoyés aux numéros de la liste partent vers la passerelle. Les autres restent sur le téléphone.
Ne sont pas relayés : les messages RCS, les MMS (photo, groupe) et tout message de plus d'une heure.

## 3. Contrat pour l'horloge (ESP32 / ESP8266)

    GET https://xendev.eu/passerelle-horloge?horloge=gilbert
    X-Cle: CLE_LECTURE

Réponse 200, sans message : `null`. Avec un message :

    {"id":1798455892,"de":"xen","texte":"Coucou papa","envoye":1798455892,"heure":"12:04","expire_dans":3600}

| Champ | Sens |
|---|---|
| `id` | nouveau à chaque message, toujours croissant, tient dans un `uint32_t` |
| `envoye` / `heure` | réception par la passerelle : secondes Unix / heure de Paris |
| `expire_dans` | secondes d'affichage restantes |

- `id` différent du dernier affiché : afficher le message. `null` : remettre le saint.
- Tout autre code que 200, ou une réponse qui n'est pas du JSON : ne rien changer à l'écran et réessayer plus tard.
- Le serveur retire les emojis, remplace les guillemets typographiques et coupe à 480 caractères.

### Accusé de lecture (bouton de l'horloge)

    POST https://xendev.eu/passerelle-horloge
    X-Cle: CLE_LECTURE
    {"horloge":"gilbert","lu":1798455892}      lu = id du message affiché

Réponse 200 `{"ok":true,"connu":true}`, y compris si l'accusé est renvoyé : la première heure est gardée. `connu` vaut `false` si le message n'est plus dans l'historique ; inutile alors de réessayer. Lire un message ne le retire pas de l'écran.

## 4. Contrat d'envoi

    POST https://xendev.eu/passerelle-horloge
    X-Cle: CLE_ENVOI
    {"a":"gilbert","de":"xen","texte":"..."}      texte = CLEAR (toute casse) : efface

Programmer : `POST /programmes` avec en plus `"quand":<secondes Unix>`. Annuler : `DELETE /programmes?id=<id>`. État des horloges et dernière lecture : `GET /alertes`.

Codes d'erreur : 400 demande mal formée, 401 clé refusée, 404 horloge inconnue, 413 trop long.

Tests du serveur : `node serveur/test.js`

Essai sur PC : dans `serveur`, `docker compose -f docker-compose.local.yml up -d --build`, puis http://localhost:8095 avec la clé `essai-local-cle-envoi-2026`.

Simulateur : le même compose lance http://localhost:8096, un téléphone et une horloge simulés pour essayer le trajet complet. Il ne doit jamais être mis en ligne.
