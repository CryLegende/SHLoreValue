<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHLoreValue

*Affiche dans le lore des items leur valeur en niveau d'île SuperiorSkyblock2 et leur prix de revente ShopGUIPlus (côté client, via ProtocolLib).*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Affiche dans le lore des items leur valeur en niveau d'île SuperiorSkyblock2 (côté client, via ProtocolLib).

Une seconde ligne donne le prix de revente à la boutique ShopGUIPlus (`sellPrice` divisé par `quantity`, lu dans `plugins/ShopGUIPlus/shops/*.yml`). Seuls les objets simples ont ce prix, sans nom, lore, enchantements ni données, car ce sont les seuls que la boutique reprend ; si plusieurs lignes existent pour un même matériau, le meilleur prix est gardé. Un objet seul utilise `sell-lore-text`, une pile de plusieurs objets `sell-lore-stack-text` avec le prix de la pile et le nombre d'objets.

Un objet qui a déjà un lore ou un nom (boutons de menu, objets spéciaux) n'est jamais touché, et les joueurs en créatif ne reçoivent aucune ligne ajoutée, le client la gardant sinon comme un vrai lore.

Utilisé sur : **Opale**.

## Dépendances

- Obligatoires : `ProtocolLib`
- Lus au démarrage et au rechargement, sans être requis : le fichier de valeurs de `SuperiorSkyblock2` et les boutiques de `ShopGUIPlus`

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shlorevalue reload` | — | Recharge `config.yml`, `messages.yml`, le fichier de valeurs de SuperiorSkyblock2 et les boutiques de ShopGUIPlus (console comprise). Si l'un est absent ou invalide, rien ne change et le message donne le fichier et l'erreur. Un inventaire déjà ouvert garde son ancien lore jusqu'à son prochain rafraîchissement. | `shlorevalue.admin.reload` |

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
├── <a href="src/main/resources/config.yml">config.yml</a>     format du lore, chemin du fichier de valeurs de SuperiorSkyblock2, prix de revente
└── <a href="src/main/resources/messages.yml">messages.yml</a>   messages de la commande
</pre>

Clés du prix de revente dans `config.yml`

| Clé | Rôle |
|---|---|
| `sell-lore-enabled` | Active la ligne de prix de revente |
| `sell-lore-text` | Ligne d'un objet seul, avec `%price%` |
| `sell-lore-stack-text` | Ligne d'une pile, avec `%price%`, `%total%` et `%amount%` |
| `price-format` | Format des nombres (`#,##0.##`) |
| `shopguiplus-shops-path` | Dossier des boutiques de ShopGUIPlus, relatif au dossier du serveur |

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
