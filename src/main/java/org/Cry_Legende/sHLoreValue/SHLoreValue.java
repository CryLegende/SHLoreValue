package org.Cry_Legende.sHLoreValue;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import io.papermc.paper.datacomponent.DataComponentTypes;
import org.Cry_Legende.socle.ConversionObjets;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.FichierYaml;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.socle.Socle;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Pattern;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public class SHLoreValue extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PERMISSION_RELOAD = "shlorevalue.admin.reload";
    private static final String MESSAGES_FILE = "messages.yml";

    // Table optimisée : contient directement la ligne de lore finale pour chaque matériau. Elle n'est jamais modifiée
    // après sa publication : un reload en construit une nouvelle et l'échange d'un coup, les threads de paquets
    // lisent toujours une table complète.
    private volatile Map<Material, String> cachedLoreLines = Map.of();
    private volatile YamlConfiguration messages = new YamlConfiguration();
    private PaquetsObjets paquets;
    // Ligne de lore telle que le client la voit, valeur quelconque : un objet qui la porte en vrai l'a reçue d'un
    // client en créatif (il renvoie les objets tels qu'il les affiche)
    private volatile Pattern bakedLine;
    private ConversionObjets conversion;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        // config.yml et messages.yml, complétés par les options nouvelles du jar
        YamlConfiguration config;
        try {
            config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(e.getMessage() + ". Réglages d'origine en attendant : corriger puis /shlorevalue reload.");
            config = jarFile("config.yml");
        }
        try {
            messages = FichierConfig.charger(this, MESSAGES_FILE);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(e.getMessage() + ". Textes d'origine en attendant : corriger puis /shlorevalue reload.");
            messages = jarFile(MESSAGES_FILE);
        }
        paquets = new PaquetsObjets(this);
        loadConfigValues(config);
        startConversion();
        PacketEvents.getAPI().getEventManager().registerListener(paquets);
        getServer().getPluginManager().registerEvents(this, this);

        PluginCommand command = getCommand("shlorevalue");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }

    }

    @Override
    public void onDisable() {
        if (paquets != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(paquets);
            paquets = null;
        }
        if (conversion != null) {
            conversion.arreter();
            conversion = null;
        }
    }

    /**
     * Objets qui portent la ligne en vrai (lore d'une seule ligne au format de lore-text) : la ligne est retirée, ils
     * redeviennent l'objet normal et s'empilent avec les autres. Matières suivies : celles qui ont une valeur.
     */
    private void startConversion() {
        if (conversion != null) {
            conversion.arreter();
        }
        conversion = new ConversionObjets(this, cachedLoreLines.keySet(), (objet, porteur) -> withoutBakedLine(objet));
    }

    private ItemStack withoutBakedLine(ItemStack item) {
        Pattern pattern = bakedLine;
        if (pattern == null) {
            return null;
        }
        // Le lore seul : la meta recopie tous les composants de l'objet, et presque aucun ne porte la ligne
        io.papermc.paper.datacomponent.item.ItemLore lore = item.getData(DataComponentTypes.LORE);
        List<Component> lines = lore == null ? List.of() : lore.lines();
        if (lines.size() != 1
                || !pattern.matcher(PlainTextComponentSerializer.plainText().serialize(lines.get(0)).strip()).matches()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        meta.lore(null);
        item.setItemMeta(meta);
        return item;
    }

    /** Ligne de lore-text sans couleurs, %value% pour n'importe quel nombre ; null sans %value%. */
    static Pattern bakedLinePattern(String loreText) {
        if (loreText == null) {
            return null;
        }
        String plain = ChatColor.stripColor(Couleurs.codes(loreText)).strip();
        int at = plain.indexOf("%value%");
        if (at < 0) {
            return null;
        }
        return Pattern.compile(Pattern.quote(plain.substring(0, at)) + "-?[0-9][0-9.,]*(?:E-?[0-9]+)?"
                + Pattern.quote(plain.substring(at + "%value%".length())));
    }

    /**
     * Charge les valeurs depuis le fichier de SuperiorSkyblock2 et les pré-calcule.
     */
    private void loadConfigValues(FileConfiguration config) {
        String loreTextFormat = config.getString("lore-text");
        bakedLine = bakedLinePattern(loreTextFormat);
        String ssb2ValuesPath = config.getString("superior-skyblock-values-path");

        File ssbValuesFile = ssbFile(ssb2ValuesPath);
        if (!ssbValuesFile.exists()) {
            getLogger().severe("Fichier de valeurs de SSB2 non trouvé : " + ssbValuesFile.getAbsolutePath());
            cachedLoreLines = Map.of();
            paquets.publier(Map.of());
            return;
        }

        FileConfiguration ssbConfig = YamlConfiguration.loadConfiguration(ssbValuesFile);
        cachedLoreLines = buildTable(loreTextFormat, ssbConfig);
        paquets.publier(lignesPaquets(cachedLoreLines));
        getLogger().info("Chargé " + cachedLoreLines.size() + " valeurs de blocs depuis le fichier de SuperiorSkyblock2.");
    }

    private File ssbFile(String path) {
        File serverRootFolder = this.getDataFolder().getParentFile().getParentFile();
        return new File(serverRootFolder, path);
    }

    private Map<Material, String> buildTable(String loreTextFormat, FileConfiguration ssbConfig) {
        Map<Material, String> table = new EnumMap<>(Material.class);
        for (String key : ssbConfig.getKeys(false)) {
            // Nom du jeu (STONE, stone ou minecraft:stone). Les blocs qu'un autre plugin ajoute à SuperiorSkyblock2
            // (BDC:...) n'ont pas d'objet du jeu à qui donner la ligne : laissés de côté sans avertissement
            if (blocAutrePlugin(key)) {
                continue;
            }
            Material material = NomsJeu.materiau(key, null, null);
            if (material == null) {
                getLogger().warning("Matériau '" + key + "' ignoré (invalide).");
                continue;
            }

            if (ssbConfig.isDouble(key) || ssbConfig.isInt(key)) {
                double value = ssbConfig.getDouble(key, 0.0);

                if (value > 0) {
                    table.put(material, Couleurs.codes(loreTextFormat.replace("%value%", nombre(value))));
                }
            }
        }
        return Collections.unmodifiableMap(table);
    }

    /** Une valeur sans décimale inutile : 5, 0.5, 5000000000. */
    static String nombre(double value) {
        return value == Math.rint(value) && value < 1e15 ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** Clé « PLUGIN:BLOC » d'un bloc ajouté par un autre plugin ; « minecraft:stone » reste un nom du jeu. */
    static boolean blocAutrePlugin(String key) {
        int deuxPoints = key.indexOf(':');
        return deuxPoints > 0 && !key.substring(0, deuxPoints).equalsIgnoreCase("minecraft");
    }

    /**
     * Ligne de chaque matériau sous la forme des paquets. Le texte passe une fois par la description d'un objet du
     * serveur : la ligne a exactement l'aspect qu'elle aurait sur un vrai objet (couleur, italique). Une ligne par
     * texte, partagée par les objets qui ont la même valeur.
     */
    private Map<ItemType, ItemLore> lignesPaquets(Map<Material, String> table) {
        Map<String, ItemLore> parTexte = new HashMap<>();
        Map<ItemType, ItemLore> lignes = new HashMap<>();
        List<String> inconnus = new ArrayList<>();
        for (Map.Entry<Material, String> entree : table.entrySet()) {
            Material material = entree.getKey();
            // Blocs sans objet (WALL_TORCH, POTTED_..., tiges) : jamais dans un inventaire
            if (!material.isItem()) {
                continue;
            }
            ItemType type = ItemTypes.getByName(material.getKey().toString());
            if (type == null) {
                inconnus.add(material.getKey().getKey());
                continue;
            }
            lignes.put(type, parTexte.computeIfAbsent(entree.getValue(), SHLoreValue::ligne));
        }
        if (!inconnus.isEmpty()) {
            getLogger().warning(inconnus.size() + " objet(s) inconnu(s) de packetevents, affichés sans ligne : "
                    + String.join(", ", inconnus.subList(0, Math.min(10, inconnus.size())))
                    + (inconnus.size() > 10 ? "..." : "") + ".");
        }
        return Map.copyOf(lignes);
    }

    private static ItemLore ligne(String texte) {
        ItemStack sonde = new ItemStack(Material.STONE);
        ItemMeta meta = sonde.getItemMeta();
        meta.setLore(List.of(texte));
        return new ItemLore(List.copyOf(meta.lore()));
    }

    /**
     * Relit config.yml, messages.yml et le fichier de valeurs de SuperiorSkyblock2, puis remplace la table de lores.
     * Si l'un des trois est absent ou invalide, rien n'est appliqué : l'ancienne table reste en place et le message
     * donne le fichier et l'erreur.
     */
    private void reloadAll(CommandSender sender) {
        YamlConfiguration newConfig;
        YamlConfiguration newMessages;
        YamlConfiguration ssbConfig = new YamlConfiguration();
        String current = "config.yml";
        try {
            newConfig = FichierConfig.charger(this, current);
            current = MESSAGES_FILE;
            newMessages = FichierConfig.charger(this, current);
            // Le chemin de SSB2 est celui du nouveau config.yml, avec le défaut du jar si la clé manque
            String path = newConfig.getString("superior-skyblock-values-path");
            File ssbValuesFile = ssbFile(path);
            current = path;
            if (!ssbValuesFile.isFile()) {
                throw new IOException("fichier introuvable");
            }
            String text = Files.readString(ssbValuesFile.toPath(), StandardCharsets.UTF_8);
            FichierYaml.lire(path, text);
            ssbConfig.loadFromString(text);
        } catch (IOException | InvalidConfigurationException e) {
            String problem = problem(e);
            getLogger().severe("Rechargement annulé, " + current + " : " + problem);
            sender.sendMessage(message("reload-failed").replace("%file%", current).replace("%error%", problem));
            return;
        }

        messages = newMessages;
        Map<Material, String> table = buildTable(newConfig.getString("lore-text"), ssbConfig);
        cachedLoreLines = table;
        paquets.publier(lignesPaquets(table));
        bakedLine = bakedLinePattern(newConfig.getString("lore-text"));
        startConversion();
        getLogger().info("Rechargé : " + table.size() + " valeurs de blocs (" + sender.getName() + ").");
        sender.sendMessage(message("reloaded").replace("%count%", String.valueOf(table.size())));
    }

    /** Ce qui ne va pas dans un fichier, avec la ligne et sans le nom du fichier, que le message donne déjà. */
    private static String problem(Exception e) {
        if (e instanceof FichierYaml.Illisible unreadable) {
            return (unreadable.ligne() > 0 ? "ligne " + unreadable.ligne() + " : " : "") + unreadable.probleme();
        }
        return String.valueOf((e.getCause() instanceof InvalidConfigurationException cause ? cause : e).getMessage());
    }

    /** Contenu d'un fichier du jar, pour démarrer quand celui du serveur est illisible. */
    private YamlConfiguration jarFile(String name) {
        try (Reader in = new InputStreamReader(getResource(name), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(in);
        } catch (IOException | RuntimeException e) {
            getLogger().warning(name + " du jar illisible : " + e.getMessage());
            return new YamlConfiguration();
        }
    }

    /** Texte de messages.yml ; une clé absente du fichier du serveur reprend le texte du jar. */
    private String message(String key) {
        String text = messages.getString(key);
        return Couleurs.codes(text != null ? text : key);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean canReload = sender.hasPermission(PERMISSION_RELOAD);
        if (args.length == 1 && args[0].equalsIgnoreCase("reload") && canReload) {
            reloadAll(sender);
            return true;
        }
        if (!canReload) {
            sender.sendMessage(message("no-permission"));
            return true;
        }
        sender.sendMessage(message("usage"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission(PERMISSION_RELOAD) && "reload".startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return List.of("reload");
        }
        return List.of();
    }

    /**
     * En passant en créatif (ou en en sortant), l'inventaire est renvoyé au tick suivant : les objets déjà affichés avec
     * la ligne la perdent avant que le client puisse les renvoyer, et la retrouvent à la sortie du créatif.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void changementDeMode(PlayerGameModeChangeEvent event) {
        if (event.getNewGameMode() != GameMode.CREATIVE && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            return;
        }
        Player joueur = event.getPlayer();
        getServer().getScheduler().runTask(this, () -> {
            if (joueur.isOnline()) {
                joueur.updateInventory();
            }
        });
    }
}
