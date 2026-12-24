# Aube

Application photo Android dont l'interface reprend les codes des hybrides EOS récents : écran à gauche,
poignée avec déclencheur, molettes et touches à droite, écran Q, menus à onglets colorés.
Kotlin + Camera2, sans aucune dépendance. Android 7.0 (API 24) et plus.

Projet indépendant, sans lien avec Canon ; EOS est une marque de Canon.

![Aperçu : visée en modes P et M, écran Q, menu](docs/apercu.png)

*Captures sur émulateur : les formes colorées sont la scène de test de la caméra simulée.*

## Installer

Télécharger l'APK depuis la page [Releases](https://github.com/ahhj93/aube-camera/releases), l'ouvrir sur le
téléphone et autoriser les sources inconnues. Les photos sont rangées dans `DCIM/Aube`.

## Compiler

Ouvrir le dossier dans Android Studio, ou :

```bash
./gradlew :app:assembleRelease
```

L'APK sort dans `app/build/outputs/apk/release/`. Il est signé avec la clé de débogage de la machine :
pour remplacer une version compilée ailleurs, il faut d'abord la désinstaller.

## Commandes

| Geste | Effet |
|---|---|
| Déclencheur : appuyer | Mise au point (mi-course) |
| Déclencheur : relâcher | Photo. Glisser le doigt hors du bouton annule |
| Déclencheur maintenu, en rafale | Rafale jusqu'au relâchement |
| Touches de volume | Déclencheur |
| Molette principale | Vitesse (Tv, M, Fv) ou correction (P) |
| Molette arrière | ISO (M) ou correction (Tv, Fv, P) ; appui haut/bas/gauche/droite |
| Toucher l'image | Place le collimateur et fait le point |
| Toucher une valeur du bas | Ouvre sa réglette |
| Pincer | Zoom |
| ✱ | Mémorise l'exposition |
| INFO | Affichage : complet, + histogramme et niveau, minimal, image seule |
| Corbeille, en visée | Recentre le collimateur |

## Selon le téléphone

Les modes Tv, M et Fv, la mise au point manuelle, les kelvins et le RAW exigent un capteur qui les propose
(voir Menu → Configuration → page 2). Sinon ils sont grisés ; A+ et P restent disponibles.
L'ouverture d'un téléphone est fixe : il n'y a donc pas de mode Av.

## Code

| Fichier | Rôle |
|---|---|
| `MainActivity.kt` | Relie caméra, réglages et écrans |
| `CameraController.kt` | Camera2 : aperçu, AF, pré-éclair, rafale, RAW, reconnexion |
| `CameraCaps.kt` | Capacités du module photo |
| `Exposure.kt`, `Analyzer.kt` | Exposition semi-automatique et mesure de la lumière |
| `ColorMath.kt`, `Geometry.kt` | Kelvins, courbes, rotations |
| `Catalog.kt` | Liste des réglages, partagée par l'écran Q et les menus |
| `PhotoStore.kt` | Enregistrement dans `DCIM/Aube` et lecture |
| `ui/` | Écrans dessinés sur Canvas |

## Licence

[MIT](LICENSE)
