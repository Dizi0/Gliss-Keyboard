# Moteur et outils

Notes techniques de Gliss : décodage natif des gestes (C++17), dictionnaires, mesures.

## Structure

| Chemin | Rôle |
| --- | --- |
| `app/src/main/cpp/` | Moteur natif : DTW sur les tracés, élisions françaises, prédiction par préfixe (`libgliss_native.so`, arm64-v8a + x86_64) |
| `app/src/main/java/io/github/dizi0/gliss/engine/` | Pont JNI (`NativeDtwBridge`) et façade `NativeSwipeEngine` |
| `app/src/main/java/io/github/dizi0/gliss/ime/` | Service IME, vue clavier, barre de suggestions ; `TypingController` : toute la logique de frappe, partagée par le clavier et la zone d'essai |
| `app/src/main/java/io/github/dizi0/gliss/settings/` | Application de réglages, avec clavier d'essai intégré |
| `app/src/main/assets/lexicon_{fr,en}.tsv` | Dictionnaires `mot<TAB>poids[<TAB>élisions]` (poids 0–1, échelle log-fréquence) |
| `app/src/main/assets/emoji.txt` | Emojis par catégorie (généré par `tools/build_emoji.py`) |
| `tools/build_lexicons.py` | Régénère les dictionnaires (`pip install wordfreq` + Lexique 3.83) |
| `tools/filter_bigrams.py` | Nettoie les paires de contexte (mots absents du dictionnaire, prénoms des sous-titres) |
| `tools/native_harness/` | Banc de test du moteur C++ sur émulateur/appareil : mesure de précision (`eval.cpp`), rejeu du journal des gestes (`replay.cpp`) |

## Élisions (« cest » → c'est)

L'apostrophe ne fait jamais partie du geste. Glisser `c-e-s-t` donne **c'est**, `l-a-m-i` donne **l'ami**, `j-a-i-m-e` donne **j'aime**.

- Les formes figées (c'est, c'était, aujourd'hui, jusqu'à, quelqu'un, n'y, l'a…) sont dans le dictionnaire.
- Les élisions productives `l' d' j' n' s' m' t' qu'` sont générées au décodage, mais seulement celles que la 3e colonne du dictionnaire autorise pour ce mot. Cette colonne est calculée à partir des catégories grammaticales de Lexique 3.83 : j'/m'/t'/s'/n' seulement devant un verbe (« j'aime » oui, « j'efforts » non), d' devant un nom, un adjectif ou un infinitif, qu' devant un pronom, une préposition ou un verbe. Le moteur écarte en plus les h aspirés (pas de « l'honte »).
- Le chargeur Java préfixe chaque dictionnaire d'une directive `#lang<TAB>fr|en` : seuls les mots français acceptent l'élision.

## Construire

```powershell
.\gradlew assembleDebug testDebugUnitTest
```

## Dictionnaires

```powershell
pip install wordfreq
Invoke-WebRequest http://www.lexique.org/databases/Lexique383/Lexique383.tsv -OutFile Lexique383.tsv
python tools/build_lexicons.py --lexique Lexique383.tsv
```

Le script repart des listes existantes et y ajoute le vocabulaire fréquent de wordfreq. Il retire les fautes (« deja », « ca », « trés », « jai », « est-tu »…) et les élisions générables, puis recalcule tous les poids. Il est idempotent. Lexique 3.83 (lexique.org, CC BY-SA 4.0) sert uniquement à calculer les élisions permises ; sans lui, seules l' et d' sont générées. En français, les mots que Lexique ne connaît pas (prénoms, sigles, onomatopées : « teddy », « jd », « heuu ») perdent 0,6 zipf (`FR_UNKNOWN_PENALTY`), et les bégaiements de sous-titres (« j-je ») sont retirés.

## Contexte (mot précédent)

Le moteur tient compte du mot précédent : après « je », « pense » passe devant « pensez » ; en début de phrase, « bonjour » est favorisé. Les mêmes paires servent aux suggestions du mot suivant, affichées après un espace. Elles sont stockées dans `assets/bigrams_{fr,en}.tsv` (400 000 paires par langue), calculées sur 14 millions de lignes de sous-titres (OpenSubtitles 2018, corpus OPUS) :

```powershell
python tools/build_bigrams.py fr subs_fr.txt   # voir l'en-tête du script pour récupérer le corpus
```

Dans les sous-titres, les noms de personnages ouvrent souvent les phrases (« Teddy ! », « Frank, … ») : le contexte poussait « teddy » devant « test ». `tools/filter_bigrams.py` retire donc les paires vers un mot inconnu de Lexique (17 425 paires, surtout des prénoms) ; les noms restent dans le dictionnaire, seul le contexte cesse de les favoriser :

```powershell
python tools/filter_bigrams.py fr --lexique Lexique383.tsv
```

Les 200 000 dernières lignes ne sont pas comptées. 1 500 phrases en sont extraites dans `tools/native_harness/sentences_{fr,en}.txt` pour la mesure.

## Mesurer la précision du moteur

`tools/native_harness/eval.cpp` simule des glissés réalistes (touches visées approximativement, virages arrondis, tremblement) et compte combien de fois le bon mot sort en premier. Les réglages du moteur (`DtwDecoder::Tuning`) ont été choisis ainsi. Mesure sur les 1 500 mots les plus fréquents : 94 % en français (AZERTY), 98 % en anglais (QWERTY) ; l'ancienne version faisait 87 % en français.

Pour mesurer en phrases, chaque mot étant glissé avec le précédent comme contexte, passer `lexique.tsv:bigrams.tsv` et `sent`. `E_BIAS=1` ajoute un décalage du pouce propre à chaque geste :

```
E_BIAS=1 ./eval lexicon_fr.tsv:bigrams_fr.tsv azerty fr 1 sent < sentences_fr.txt
```

Résultats sur 300 phrases inédites, en premier choix :

| | sans contexte | avec contexte |
|---|---|---|
| Français | 93,1 % | 96,9 % |
| Français, pouce décalé | 89,4 % | 95,2 % |
| Anglais | 95,2 % | 97,1 % |
| Anglais, pouce décalé | 92,0 % | 95,4 % |

## Gestes trop courts

Un glissé rapide s'arrête souvent avant la dernière touche : « je » finit entre R et T. Le moteur en tient compte de trois façons :

- le dessin du mot peut rétrécir (jusqu'à 70 %) pour suivre un geste plus court, vers son début, sa fin ou son centre selon ce qui colle aux extrémités du geste, avec un coût (`shrink_min`, `shrink_cost`, `shrink_pivot`). Un mot long comme « junior » ne rentre toujours pas dans un geste court ;
- la dernière lettre est cherchée parmi les 8 touches les plus proches de la fin du geste, au lieu de 4 (`end_keys`) ;
- les abréviations sans voyelle (jr, jt, dr, st…) sont retirées du dictionnaire français, sauf celles qu'on tape vraiment (svp, mdr, rdv, sms…).

`E_SHRINK=0.3` dans `eval` simule ces gestes raccourcis (`E_PIVOT_START=1` : le doigt part bien de la première touche et s'arrête trop tôt). Mesures en phrases, pouce décalé :

| | gestes nets | raccourcis | très raccourcis |
|---|---|---|---|
| Français, avant | 94,6 % | 65,8 % | 45,5 % |
| Français, maintenant | 93,5 % | 81,4 % | 63,5 % |
| Anglais, avant | 95,3 % | 65,5 % | 47,0 % |
| Anglais, maintenant | 94,1 % | 78,9 % | 62,1 % |

## Apprentissage

Le clavier apprend des corrections (`prefs/UserHistory.java`, fichier `user_history.tsv` dans les données de l'app, rien n'est envoyé) :

- un mot glissé et gardé compte un peu, un mot tapé lettre par lettre davantage, un mot choisi dans la barre beaucoup ;
- un mot remplacé par une suggestion, ou effacé juste après le glissé, est rejeté et recule ;
- les paires « mot précédent → mot » sont apprises aussi.

Le moteur ajoute ces bonus aux poids du dictionnaire (`setUserBonus`). « Oublier », dans Saisie, efface tout.

## Journal des gestes

Pour régler le moteur sur une vraie façon de glisser plutôt que sur des gestes simulés. Désactivé par défaut : Réglages › Journal des gestes › « Enregistrer mes gestes ».

Chaque glissé est noté dans `files/gesture_log.tsv` (données privées de l'app) avec ce que l'utilisateur en a fait :

| issue | sens |
|---|---|
| `kept` | le mot proposé est resté |
| `picked` | un autre mot a été choisi dans la barre (`final`) |
| `retry` | effacé aussitôt, puis réécrit autrement au même endroit (`final` = le mot réécrit) |
| `erased` | effacé, intention inconnue (ignoré au rejeu) |

Les glissés de la zone d'essai des réglages sont notés aussi, avec la source en dernière colonne (`ime` : le clavier dans une autre app, `preview` : la zone d'essai ; `R_SRC=preview ./replay …` n'en garde qu'une). Une ligne contient aussi la langue, le mot précédent, les suggestions, les centres des touches et le tracé (pixels). Le journal contient donc le texte glissé : il ne quitte le téléphone que par « Exporter » (fichier `.tsv` choisi par l'utilisateur). Au-delà de 6 Mo, la moitié la plus ancienne est supprimée. « Effacer » le vide.

`tools/native_harness/replay.cpp` rejoue un journal exporté avec le moteur actuel, sans les habitudes apprises, et liste les ratés. Les variables de réglage de `eval` (`T_SHMIN`, `T_EKEYS`, `T_CTX`…) s'appliquent aussi, pour comparer deux réglages sur les mêmes gestes :

```
./replay lexicon_fr.tsv:bigrams_fr.tsv fr < gliss_gestes.tsv
T_EKEYS=6 ./replay lexicon_fr.tsv:bigrams_fr.tsv fr < gliss_gestes.tsv
```

Le premier vrai journal (13 gestes, 3 ratés : « oued » pour *pas*, « n'investi » pour *niveau*, « ferlez » pour *déjà*) a montré que le moteur faisait trop confiance à la touche exacte de départ et d'arrivée, et pas assez à la fréquence des mots. Changements :

- `freq` 0,55 → 0,85 et `endpoint` 0,8 → 0,4 : les mots rares (« oued », « ferlez ») ne passent plus devant les mots courants pour un doigt posé une touche à côté ;
- plus d'élision j'/n'/s'/m'/t' devant un participe passé seul (« n'investi », « j'aimé ») : 2 179 formes concernées.

Sur 300 phrases simulées en français : gestes nets 96,9 → 96,3 %, pouce décalé 94,1 → 94,9 %, raccourcis 80,4 → 84,0 %, très raccourcis 67,0 → 72,8 %. En anglais, raccourcis 78,9 → 83,4 %. Le journal passe de 10/13 à 13/13.

Le deuxième journal (46 gestes, dont 33 dans la zone d'essai) a montré l'inverse des gestes trop courts : un doigt levé encore en mouvement dépasse la dernière lettre dans le sens du geste (« pas » finit sur D, « test » sur Y, « fait » commence sur C). Le moteur lit donc aussi chaque mot prolongé au-delà de ses extrémités, dans leur propre direction, jusqu'à 1,2 touche (`overshoot_max`), pour 0,25 par touche (`overshoot_cost`). `E_OVER=1.0` dans `eval` simule ces dépassements : 89,1 → 91,6 % en français, 87,6 → 90,7 % en anglais, pour −0,3 point sur les gestes nets. Décodage : environ 21 ms au lieu de 15 sur un Galaxy Z Fold3.

Pour comprendre un raté : `replay` compilé avec `-DGLISS_DEBUG` et `D_WORDS=test,teddy` détaille le coût de ces mots (forme, extrémités, longueur, fréquence) pour chaque lecture (sur les touches, rétrécie, prolongée). `R_COST=1` affiche les scores. `replay` ne rejoue pas les habitudes apprises : un mot que le téléphone a trouvé grâce à elles peut y apparaître raté.

Un `retry` où l'on a changé d'avis (et non corrigé le clavier) compte à tort comme un raté ; sur quelques centaines de gestes, c'est négligeable.

## Effacer

Comme sur le Swype d'origine : juste après un glissé, Retour arrière efface tout le mot et son espace automatique. Après un espace ou une autre touche, il efface lettre par lettre. Avec une sélection (Gliss+A ou « Tout sélectionner » d'Android), il efface toute la sélection.

## Saisie

- **Touche Gliss** : appui court, raccourcis d'édition (Gliss + A, C, X, V, Z) ; appui long, réglages (plus de roue crantée dans la barre, qui garde sa place pour les suggestions).
- **Entrée** suit l'action du champ : envoyer (avion en papier), suivant, rechercher, OK. Dans les messageries, « envoyer » l'emporte même si l'appli demande de garder Entrée pour aller à la ligne.
- **Curseur** : maintenir Espace (300 ms, petite vibration) puis glisser, un caractère par 20 dp. Un glissé sur Espace sans maintien reste un espace ; maintenir puis relâcher sans bouger change la langue.
- **Espace automatique** : une lettre tapée juste après un mot glissé commence un nouveau mot (« retour » puis « a » donne « retour a »). La ponctuation reste collée au mot.
- **Accents** : un mot tapé lettre par lettre sans ses accents les reçoit à la fin du mot si le dictionnaire ne le connaît que sous cette forme (« deja » → « déjà », « ca » → « ça »).
- **Revenir sur un mot** : poser le curseur sur un mot précédent, ou effacer jusqu'à lui, réaffiche ses suggestions : les autres candidats de son glissé (40 derniers mots glissés), sinon les complétions. Le choix remplace tout le mot, lettres après le curseur comprises.

## Emojis

Bouton ☺ de la barre de suggestions, ou appui long sur Entrée. Les récents sont mémorisés.

```powershell
python tools/build_emoji.py emoji-test.txt   # https://unicode.org/Public/emoji/15.1/emoji-test.txt
```
