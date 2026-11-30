# Soundboard pour Fire 7

Une soundboard native, légère et hors ligne, pensée pour la **tablette Amazon Fire 7 de 5e génération (2015)** : Fire OS 5 (Android 5.1), 1 Go de RAM, écran 1024 × 600.

![Capture d'écran sur la Fire 7](docs/screenshot.png)

## Fonctionnalités

- **Grille de tuiles** (4 colonnes) : une touche lance le son, une seconde l'arrête.
- **Volume par tuile** grâce à un curseur séparé de la zone de lecture : régler le volume ne déclenche jamais le son.
- **Volume général** et bouton **Tout arrêter** dans l'en-tête.
- **Catégories personnalisées** : créez-les avec **+**, renommez-les ou supprimez-les par un appui long sur l'onglet (les sons ne sont jamais supprimés avec leur catégorie).
- **Appui long sur une tuile** : Déplacer (glisser-déposer pour réordonner), Renommer, Changer de catégorie, Supprimer.
- **Import** de fichiers mp3, ogg, wav et m4a, copiés dans le stockage interne de l'app.
- **Réglages** : sons simultanés ou un seul à la fois, thème sombre ou clair.
- **Niveau de batterie** dans la barre du bas (la barre d'état est masquée en plein écran) : éclair en charge, rouge sous 15 %.
- **Plein écran immersif**, écran maintenu allumé, paysage verrouillé, pause automatique en arrière-plan et gestion du focus audio.
- **Aucun réseau, aucune pub, aucun suivi**, aucun Google Play Services.

## Sous le capot

| | |
|---|---|
| Langage | Kotlin, Views classiques + RecyclerView (pas de Compose, trop lourd pour la Fire) |
| SDK | minSdk 22 · compileSdk / targetSdk 36 |
| Audio | SoundPool pour les sons courts (≤ ~1 Mo décodé), MediaPlayer pour les longs |
| Données | JSON dans le stockage interne (`sounds.json`) + SharedPreferences |
| Build | AGP 9.5.3 · Gradle 9.8.2 (wrapper) · JDK 21 dans le conteneur |
| Polices | Space Grotesk et Inter, embarquées (licence SIL OFL, voir `licenses/`) |

## Compiler avec Podman

Il n'est nécessaire d'installer ni Android Studio, ni le SDK, ni un JDK : seul [Podman](https://podman.io) est requis.

```bash
./build.sh            # APK debug   -> dist/soundboard.apk
./build.sh release    # APK release (R8), même clé de signature
```

Sous Windows :

```powershell
.\build.ps1
.\build.ps1 release
```

Le script :
- vérifie que la `podman machine` est démarrée sous macOS et Windows, et la démarre si besoin (4 Go de RAM conseillés) ;
- utilise l'image `ghcr.io/cirruslabs/android-sdk:36`, **épinglée par digest**, qui contient JDK 21, platform 36, build-tools 36.0.0 et platform-tools ;
- tourne en rootless avec `--userns=keep-id`, pour que les fichiers générés vous appartiennent, et monte le projet avec `:Z` pour SELinux ;
- garde le cache Gradle dans le volume nommé `gradle-cache`, ce qui accélère les builds suivants ;
- force `--platform linux/amd64` sur les hôtes ARM (Mac Apple Silicon…), car `aapt2` n'existe qu'en x86_64 sous Linux.

### Signature

L'APK est signé avec une clé fixe versionnée dans le dépôt : `keystore/debug.keystore` (mot de passe `android`). Chaque build porte ainsi la même signature, et une mise à jour s'installe **sans désinstaller l'app, donc sans perdre vos sons**. C'est une clé de debug : ne l'utilisez pas pour publier sur un store.

## Installer sur la Fire

### Avec adb (depuis votre ordinateur)

1. Sur la Fire, ouvrez **Paramètres › Options de l'appareil › À propos de la tablette** et touchez 7 fois **Numéro de série** pour faire apparaître les options pour les développeurs.
2. Ouvrez **Paramètres › Options de l'appareil › Options pour les développeurs** et activez **Activer ADB**.
3. Branchez la tablette en USB et acceptez l'autorisation de débogage qui s'affiche, puis lancez :

```bash
adb devices
adb install -r dist/soundboard.apk
```

### Sans adb

1. Ouvrez **Paramètres › Sécurité** et activez **Applications de sources inconnues**.
2. Copiez `soundboard.apk` sur la tablette, par exemple dans le dossier `Download`.
3. Ouvrez-le depuis l'app **Documents** et touchez **Installer**.

## Structure

```
app/src/main/java/fr/tablette/soundboard/
  MainActivity.kt      écran unique : en-tête, onglets, grille, barre du bas, dialogues
  SoundAdapter.kt      tuiles (RecyclerView), mode déplacement
  AudioEngine.kt       SoundPool / MediaPlayer, volumes, pause, focus audio
  SoundRepository.kt   import, JSON, catégories, ordre, réglages
  Ui.kt, *View.kt      couleurs du thème, polices, petites vues dessinées à la main
build.sh / build.ps1   build Podman
keystore/              clé de signature fixe
```

## Licences

Les polices **Space Grotesk** et **Inter** sont distribuées sous licence SIL Open Font License 1.1 (voir `licenses/`).
