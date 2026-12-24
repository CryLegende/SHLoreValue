<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHLoreValue

*Affiche dans le lore des items leur valeur en niveau d'île SuperiorSkyblock2 (côté client, via packetevents).*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Affiche dans le lore des items leur valeur en niveau d'île SuperiorSkyblock2 (côté client, via packetevents).

- L'objet du serveur n'est jamais modifié, et un objet qui a déjà une description n'est pas touché.
- Seuls les deux paquets d'inventaire (une case, toutes les cases d'une fenêtre) sont lus, sur les fils réseau et
  jamais sur le fil principal du serveur. Un objet sans composant (le cas courant d'un bloc) reçoit sa ligne par
  quelques octets glissés dans le paquet, sans le décoder ni le réécrire ; un objet avec composants est décodé seul.
  Ce format est vérifié au démarrage contre l'encodage de packetevents : s'il change avec une version du jeu, le
  paquet est décodé en entier et un avertissement le dit dans la console.
- Un joueur en mode créatif ne voit pas la ligne : en créatif, le client renvoie les objets tels qu'il les voit et la
  ligne serait devenue une vraie description de l'objet. Son inventaire est renvoyé quand il passe en créatif ou en
  sort.
- Un objet qui porte cette ligne en vraie description (une seule ligne au format de `lore-text`, quelle que soit la
  valeur) la perd : il redevient l'objet normal et s'empile avec les autres. Ces objets sont remplacés dans
  l'inventaire et le coffre de l'End d'un joueur à sa connexion, dans un conteneur posé quand un joueur l'ouvre, et
  dans l'inventaire du joueur après un ramassage, à la fermeture d'un inventaire et toutes les 30 s environ.

Utilisé sur : **Opale**.

## Dépendances

- Obligatoires : `packetevents`

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shlorevalue reload` | — | Recharge `config.yml`, `messages.yml` et le fichier de valeurs de SuperiorSkyblock2 (console comprise). Si l'un est absent ou invalide, rien ne change et le message donne le fichier et l'erreur. Un inventaire déjà ouvert garde son ancien lore jusqu'à son prochain rafraîchissement. | `shlorevalue.admin.reload` |

`/shlorevalue` sans argument donne une ligne d'usage limitée aux sous-commandes autorisées.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shlorevalue.admin` | Toutes les sous-commandes d'administration (parent de `shlorevalue.admin.reload`). | `op` |
| `shlorevalue.admin.reload` | `/shlorevalue reload` | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHLoreValue/
├── <a href="src/main/resources/config.yml">config.yml</a>     format du lore, chemin du fichier de valeurs de SuperiorSkyblock2
└── <a href="src/main/resources/messages.yml">messages.yml</a>   messages de la commande
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
