# Gladys pour Android

*[English version](../README.md)*

Une toute petite application Android (environ 70 Ko) qui ouvre
[Gladys Assistant](https://gladysassistant.com) : **depuis la maison** quand votre
Gladys répond sur votre réseau (`http://gladys.lan` par exemple), et par
**[Gladys Plus](https://gladysassistant.com/fr/plus/)** partout ailleurs. Non
officielle.

- **Sans Google Play Services**, sans bibliothèque : uniquement Android et sa
  WebView système. Pensée pour [GrapheneOS](https://grapheneos.org) (WebView
  Vanadium), fonctionne sur tout Android 10 ou plus récent.
- **Aucune consommation une fois fermée** : pas de service en arrière-plan, pas
  de tâche planifiée, pas d'interrogation périodique. Le réseau n'est observé que
  lorsque l'application est à l'écran.
- **Reconnaissable** : le user agent de la WebView se termine par
  `GladysAndroid/<version>`, pour que Gladys et Gladys Plus distinguent cette
  application d'un navigateur.
- **Deux permissions** : Internet et état du réseau. Pas de localisation (le nom
  du Wi-Fi n'est jamais lu), pas de notification, rien n'est envoyé à qui que ce
  soit d'autre que votre Gladys.
- **Le style d'Android** : Material 3, aux couleurs de votre fond d'écran sur
  Android 12+ (Material You), thèmes clair et sombre, écran de démarrage du
  système. L'icône reprend le logo de Gladys avec un petit badge maison, pour ne
  pas la confondre avec l'application web de Gladys. Le logo garde ses couleurs
  officielles ; en mode sombre, son fond blanc devient gris très foncé.

## Fonctionnement

**Premier lancement**, deux questions posées une seule fois :

1. Avez-vous Gladys à la maison ? Si oui, son adresse (proposée :
   `http://gladys.local`, le nom annoncé sur le réseau par GladysOS ; tout autre
   nom ou IP fonctionne, `http://gladys.lan` par exemple).
2. Êtes-vous abonné à Gladys Plus ? Sans Gladys à la maison ni Gladys Plus,
   l'application ouvre la page de Gladys Plus et repose la question au lancement
   suivant.

Les réponses ne changent plus. Pour recommencer : Paramètres Android,
Applications, Gladys, Stockage, *Effacer le stockage* (ou réinstaller
l'application).

**À chaque lancement :**

- la dernière page vue s'affiche immédiatement (une image, les appuis sont
  bloqués) pendant que Gladys se charge dessous ; elle s'efface dès que la vraie
  page est dessinée ;
- en Wi-Fi, Ethernet ou VPN, l'application interroge votre Gladys à la maison
  (`GET /api/v1/ping`, 1,5 s au plus, sans suivre les redirections pour ne pas
  prendre un portail captif pour Gladys). Elle répond : Gladys depuis la maison.
  Elle ne répond pas : Gladys Plus. En données mobiles seules : Gladys Plus
  directement ;
- la page où vous étiez (`/dashboard/2`...) est rouverte, à la maison comme par
  Gladys Plus ;
- un petit message en bas dit toujours ce qui se passe (recherche de Gladys à la
  maison, ouverture, bascule, pas de réseau, nouvel essai).

**Pendant que l'application est à l'écran**, un changement de réseau (vous
quittez la maison, vous rentrez) bascule tout seul entre Gladys à la maison et
Gladys Plus.

**De retour dans l'application après un moment**, la page est prévenue qu'elle a
été cachée puis qu'elle est de nouveau visible : l'interface de Gladys vérifie
alors sa connexion à Gladys (ou à Gladys Plus) et la rétablit avant d'envoyer la
moindre commande. Allumer une lampe juste après être revenu fonctionne donc.

Vous vous connectez une fois à la maison et une fois sur Gladys Plus : ce sont
deux sites distincts, avec chacun sa session et son compte, toutes deux
conservées. Sur une page de connexion, un bandeau indique laquelle c'est (votre
Gladys à la maison, avec son adresse, ou Gladys Plus) et donc quel compte
utiliser. Juste après votre première connexion à la maison, l'application
ouvre la connexion à Gladys Plus (*Dernière étape*, ou *Plus tard*), pour que
Gladys fonctionne aussi hors de chez vous sans mauvaise surprise ; ensuite tout
redevient automatique. Les gestionnaires de mots de passe (1Password,
Bitwarden...) remplissent ces formulaires via le service de saisie automatique
d'Android sur Gladys Plus (HTTPS). La WebView ne leur présente jamais une page en
HTTP (`http://gladys.lan`) : la page de connexion de la Gladys de la maison en
HTTP ouvre donc un formulaire natif qu'ils remplissent, que l'application saisit
dans la page et envoie (rien n'est conservé), puis affiche *Connexion…* jusqu'à
la réponse de Gladys (un refus s'affiche dans le formulaire). *Utiliser la page
de Gladys* le ferme ; le bouton du bandeau le rouvre. Chromium ne présente aux
gestionnaires que les pages HTTPS au certificat valide : avec HTTPS à la maison,
la page elle-même est remplie.

**Langue** : français ou anglais, selon le téléphone. Sur Android 13+,
Paramètres, Applications, Gladys, Langue la choisit pour cette application
seulement. La langue de l'interface de Gladys elle-même est celle de votre
compte Gladys.

**Bouton retour** : revient en arrière dans Gladys, jamais vers une page de
connexion ni vers la page racine (qui ne fait que rediriger) ; sinon
l'application passe en arrière-plan sans se fermer, la réouverture est alors
immédiate.

## Limites

- L'adresse à la maison doit être la racine de Gladys (`http://hôte[:port]`), en
  HTTP, ou en HTTPS avec un certificat de confiance pour le téléphone (une
  autorité installée par vous sur le téléphone est acceptée pour elle, jamais
  pour Gladys Plus).
- `gladys.local` est trouvé par mDNS : si votre téléphone ou votre réseau ne le
  résout pas, saisissez plutôt l'adresse IP de votre Gladys.
- Si le Wi-Fi de la maison n'a pas d'accès Internet, Android peut garder les
  données mobiles comme réseau : l'application utilise alors Gladys Plus.
- Les liens vers d'autres sites, les téléchargements et les intégrations de
  Gladys qui se connectent ailleurs (OAuth) s'ouvrent dans votre navigateur.

## Installation

Avec [Obtainium](https://github.com/ImranR98/Obtainium) : ajoutez l'application
depuis `https://github.com/LM1LC3N7/gladys-android`. Il installe l'APK de la
dernière [version](https://github.com/LM1LC3N7/gladys-android/releases) et
signale les mises à jour. Chaque version publie aussi l'empreinte SHA-256 de son
APK.

## Licence

[Apache-2.0](../LICENSE). Gladys Assistant et Gladys Plus appartiennent au projet
Gladys Assistant ; cette application n'y est pas affiliée. L'icône est dérivée
du logo de Gladys Assistant : voir [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
